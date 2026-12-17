package com.travelagent.travelplanner.agent.application;

import java.math.BigDecimal;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.travelagent.travelplanner.agent.infrastructure.AgentGatewayClient;
import com.travelagent.travelplanner.agent.infrastructure.persistence.PlanningSessionMapper;
import com.travelagent.travelplanner.agent.infrastructure.persistence.PlanningTripOwner;
import com.travelagent.travelplanner.chat.infrastructure.persistence.TripRequestInsert;
import com.travelagent.travelplanner.chat.infrastructure.persistence.TripRequestMapper;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.itinerary.application.engine.ItineraryRepository;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.SavedItinerary;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 完稿落库：把 agent 的成稿写进 {@code itineraries}，并留一份 agent 原文快照。
 *
 * <p>为什么需要它：成稿的权威来源一直是 agent 进程内的 run 台账，Java 这边只做转发。
 * 服务一重启，run 没了，用户在历史会话里就只剩一句"行程已生成"的文本，右侧地图和日程全空。
 * 这个实现补上"生成完就落库"这一步，生成过的行程从此不依赖 agent 是否还活着。</p>
 *
 * <p>幂等：{@code itinerary_runs} 以 run_id 为主键，同一 run 只落一版；
 * 重新生成会产生新 run，按需求（trip_requests）累加版本号，旧版本取消 current。</p>
 *
 * <p>结构差异：agent 输出 snake_case（{@code days_count / segments}），
 * 域模型是 camelCase，中间由 {@link AgentItineraryMapper} 搬运；
 * 原文另存 {@code itinerary_agent_payload}，供规划页历史恢复原样渲染。</p>
 */
@Component
public class AgentRunItineraryHandler implements AgentRunCompletionHandler {

    private static final Logger log = LoggerFactory.getLogger(AgentRunItineraryHandler.class);

    /** 只落成功的成稿。 */
    private static final String STATUS_COMPLETED = "completed";

    private final AgentGatewayClient gatewayClient;

    private final AgentItineraryMapper itineraryMapper;

    private final PlanningSessionMapper planningSessionMapper;

    private final TripRequestMapper tripRequestMapper;

    private final ItineraryRepository itineraryRepository;

    private final TransactionTemplate transactionTemplate;

    /**
     * 构造落库处理器。
     *
     * @param gatewayClient 智能体网关，成稿回调没带 JSON 时用来补拉
     * @param itineraryMapper 成稿结构映射
     * @param planningSessionMapper 会话与落库绑定的查询
     * @param tripRequestMapper 需求记录 Mapper
     * @param itineraryRepository 行程仓储
     * @param transactionTemplate 事务模板，写库段显式包事务
     */
    public AgentRunItineraryHandler(
            AgentGatewayClient gatewayClient,
            AgentItineraryMapper itineraryMapper,
            PlanningSessionMapper planningSessionMapper,
            TripRequestMapper tripRequestMapper,
            ItineraryRepository itineraryRepository,
            TransactionTemplate transactionTemplate) {
        this.gatewayClient = gatewayClient;
        this.itineraryMapper = itineraryMapper;
        this.planningSessionMapper = planningSessionMapper;
        this.tripRequestMapper = tripRequestMapper;
        this.itineraryRepository = itineraryRepository;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * 处理一次完稿回调。
     *
     * @param completion 回调载荷
     */
    @Override
    public void handle(AgentRunCompletion completion) {
        if (completion == null || !STATUS_COMPLETED.equals(completion.status())) {
            return;
        }
        String runId = completion.runId();
        if (runId == null || runId.isBlank()) {
            return;
        }
        if (planningSessionMapper.findItineraryIdByRun(runId) != null) {
            log.debug("run 已落库，跳过 run={}", runId);
            return;
        }
        JsonNode source = resolveItinerary(completion, runId);
        if (source == null) {
            log.debug("run 没有成稿，跳过落库 run={}", runId);
            return;
        }
        TripItinerary content = itineraryMapper.toTripItinerary(source);
        if (content == null) {
            log.warn("成稿结构无法识别，跳过落库 run={}", runId);
            return;
        }
        PlanningTripOwner owner = resolveOwner(completion, runId);
        if (owner == null) {
            log.warn("成稿找不到对应会话，跳过落库 run={} trip={}", runId, completion.tripId());
            return;
        }
        String payloadJson = source.toString();
        try {
            transactionTemplate.executeWithoutResult(status -> write(runId, owner, content, payloadJson));
        } catch (RuntimeException exception) {
            log.warn("成稿落库失败 run={} conversation={}：{}", runId, owner.conversationId(),
                    exception.getMessage());
        }
    }

    /**
     * 写库段：补需求记录、关闭旧版本、插入新版本、记绑定与原文。
     *
     * @param runId run 标识
     * @param owner 会话归属
     * @param content 行程内容
     * @param payloadJson agent 原文
     */
    private void write(String runId, PlanningTripOwner owner, TripItinerary content, String payloadJson) {
        TripItinerary normalized = normalize(content, owner);
        long tripRequestId = ensureTripRequest(owner, runId);
        int version = 1;
        var current = itineraryRepository.findCurrentByRequest(tripRequestId);
        if (current.isPresent()) {
            SavedItinerary previous = current.get();
            if (!itineraryRepository.closeCurrent(previous.id(), previous.version())) {
                log.warn("旧版本未能关闭，放弃本次落库 run={} tripRequest={}", runId, tripRequestId);
                return;
            }
            version = previous.version() + 1;
        }
        Long departmentId = planningSessionMapper.findDepartmentId(owner.userId());
        SavedItinerary saved = itineraryRepository.insert(new SavedItinerary(
                0L,
                tripRequestId,
                owner.userId(),
                departmentId,
                version,
                ItineraryStatus.READY,
                true,
                normalized.budget() == null ? BigDecimal.ZERO.setScale(2) : normalized.budget().total(),
                normalized.title(),
                normalized,
                null,
                null,
                null));
        planningSessionMapper.insertAgentPayload(saved.id(), runId, payloadJson);
        planningSessionMapper.bindRun(runId, saved.id(), tripRequestId);
        log.info("成稿落库完成 run={} itinerary={} conversation={} days={}",
                runId, saved.id(), owner.conversationId(), normalized.days().size());
    }

    /**
     * 补齐落库必填项：标题为空时用会话标题兜底，天数至少 1。
     *
     * <p>{@code itineraries.title} 是 NOT NULL，agent 偶尔只给 days 不给 title，
     * 直接写库会整条失败——而这正是"明明生成成功却什么都没存"的来源之一。</p>
     *
     * @param content 成稿内容
     * @param owner 会话归属
     * @return 可落库的内容
     */
    private TripItinerary normalize(TripItinerary content, PlanningTripOwner owner) {
        TripItinerary normalized = content;
        if (normalized.title() == null || normalized.title().isBlank()) {
            String fallback = owner.title() == null || owner.title().isBlank() ? "未命名行程" : owner.title();
            normalized = normalized.withTitle(fallback);
        }
        if (normalized.totalDays() < 1 && !normalized.days().isEmpty()) {
            normalized = new TripItinerary(normalized.title(), normalized.summary(), normalized.startDate(),
                    normalized.days().size(), normalized.travelers(), normalized.destinations(),
                    normalized.days(), normalized.budget(), normalized.warnings(), normalized.evidences());
        }
        return normalized;
    }

    /**
     * 取需求主键，历史会话缺需求记录时补建一条。
     *
     * @param owner 会话归属
     * @param runId run 标识
     * @return 需求主键
     */
    private long ensureTripRequest(PlanningTripOwner owner, String runId) {
        Long existing = tripRequestMapper.findIdByConversation(owner.conversationId());
        if (existing != null) {
            return existing;
        }
        TripRequestInsert insert = new TripRequestInsert(
                owner.conversationId(),
                "{\"source\":\"agent\",\"runId\":\"" + runId + "\",\"query\":\""
                        + escape(owner.title()) + "\"}");
        tripRequestMapper.insert(insert);
        if (insert.getId() == null) {
            throw new IllegalStateException("需求记录插入后未回填主键");
        }
        return insert.getId();
    }

    /**
     * 会话归属：优先用载荷里的 tripId，没有就按 run 反查。
     *
     * @param completion 回调载荷
     * @param runId run 标识
     * @return 会话归属
     */
    private PlanningTripOwner resolveOwner(AgentRunCompletion completion, String runId) {
        String tripId = completion.tripId();
        if (tripId != null && !tripId.isBlank()) {
            PlanningTripOwner owner = planningSessionMapper.findTripOwner(tripId);
            if (owner != null) {
                return owner;
            }
        }
        return planningSessionMapper.findTripOwnerByRun(runId);
    }

    /**
     * 成稿 JSON：回调带了就用，没带就向 agent 补拉一次。
     *
     * @param completion 回调载荷
     * @param runId run 标识
     * @return 成稿节点，拿不到时为 null
     */
    private JsonNode resolveItinerary(AgentRunCompletion completion, String runId) {
        JsonNode node = completion.itinerary();
        if (node != null && !node.isNull()) {
            return node;
        }
        try {
            AgentGatewayClient.ItineraryPayload payload = gatewayClient.getItinerary(runId);
            JsonNode fetched = payload.itinerary();
            return fetched == null || fetched.isNull() ? null : fetched;
        } catch (BusinessException exception) {
            log.warn("补拉成稿失败 run={}：{}", runId, exception.getMessage());
            return null;
        }
    }

    /**
     * JSON 字符串转义，避免会话标题里的引号破坏结构。
     *
     * @param text 原文
     * @return 转义后的文本
     */
    private String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ");
    }
}
