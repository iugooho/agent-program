package com.travelagent.travelplanner.agent.application;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.agent.api.dto.AgentItineraryResponse;
import com.travelagent.travelplanner.agent.api.dto.AgentRunAcceptedResponse;
import com.travelagent.travelplanner.agent.api.dto.AgentRunStatusResponse;
import com.travelagent.travelplanner.agent.api.dto.GenerateTripRequest;
import com.travelagent.travelplanner.agent.api.dto.ResumeAgentRunRequest;
import com.travelagent.travelplanner.agent.api.dto.ReworkItineraryRequest;
import com.travelagent.travelplanner.agent.infrastructure.AgentGatewayClient;
import com.travelagent.travelplanner.agent.infrastructure.AgentRunSnapshot;
import com.travelagent.travelplanner.agent.infrastructure.persistence.PlanningSessionMapper;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 行程生成的应用服务：只做参数收敛与调用编排，不碰 HTTP 细节，也不写库。
 *
 * <p>为什么几乎"只是转发"：生成的业务规则全在智能体侧（解析、取数、排期、校验、成稿），
 * Java 这边一旦也开始推理，两边规则必然漂移。这里保留的只有编排语义：
 * thread_id 怎么取、run 状态怎么映射、错误码怎么收敛。</p>
 */
@Service
public class AgentRunService {

    private static final Logger log = LoggerFactory.getLogger(AgentRunService.class);

    private final AgentGatewayClient gatewayClient;

    private final PlanningSessionMapper planningSessionMapper;

    private final ObjectMapper objectMapper;

    /**
     * 构造服务。
     *
     * @param gatewayClient 智能体服务客户端
     * @param planningSessionMapper 会话 Mapper，用于 run 台账丢失时回查落库行程
     * @param objectMapper JSON 解析器
     */
    public AgentRunService(AgentGatewayClient gatewayClient,
                           PlanningSessionMapper planningSessionMapper,
                           ObjectMapper objectMapper) {
        this.gatewayClient = gatewayClient;
        this.planningSessionMapper = planningSessionMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 触发一次行程生成。
     *
     * <p>thread_id 取前端传来的 conversationId；没传就用 {@code trip:<tripId>}。
     * 这一点很关键：LangGraph 的 checkpoint 是按 thread_id 存的，同一行程换一个 thread_id
     * 就会丢上下文重新解析，所以不能每次生成都随机生成一个。</p>
     *
     * @param tripId 行程 ID
     * @param request 生成请求
     * @param userId 当前用户 ID，未登录时为空
     * @return 受理结果
     */
    public AgentRunAcceptedResponse start(String tripId, GenerateTripRequest request, String userId) {
        return start(tripId, request, userId, "");
    }

    /**
     * 触发一次行程生成，并带上客户端 IP 供定位兜底。
     *
     * @param tripId 行程 ID
     * @param request 生成请求
     * @param userId 当前用户 ID，未登录时为空
     * @param clientIp 客户端公网 IP，未知时为空串
     * @return 受理结果
     */
    public AgentRunAcceptedResponse start(String tripId, GenerateTripRequest request, String userId, String clientIp) {
        String threadId = threadIdOf(tripId, request.conversationId());
        // IP 未知就走老的四参链路，请求体里不带 client_ip，下游按"不知道"处理
        AgentRunSnapshot snapshot = clientIp == null || clientIp.isBlank()
                ? gatewayClient.startRun(tripId, threadId, request.query(), userId)
                : gatewayClient.startRun(tripId, threadId, request.query(), userId, clientIp);
        return new AgentRunAcceptedResponse(snapshot.runId(), tripId, snapshot.status());
    }

    /**
     * 补参续跑：把用户补充的字段回灌给停在追问上的 run。
     *
     * @param runId run 标识
     * @param request 补参请求
     * @return 受理结果
     */
    public AgentRunAcceptedResponse resume(String runId, ResumeAgentRunRequest request) {
        List<Map<String, String>> answers = request.answers().stream()
                .map(answer -> Map.of("field", answer.field(), "value", answer.value()))
                .toList();
        AgentRunSnapshot snapshot = gatewayClient.resumeRun(runId, answers);
        return new AgentRunAcceptedResponse(snapshot.runId(), snapshot.tripId(), snapshot.status());
    }

    /**
     * 取消一个 run。
     *
     * @param runId run 标识
     * @return 受理结果
     */
    public AgentRunAcceptedResponse cancel(String runId) {
        AgentRunSnapshot snapshot = gatewayClient.cancelRun(runId);
        return new AgentRunAcceptedResponse(snapshot.runId(), snapshot.tripId(), snapshot.status());
    }

    /**
     * 查询 run 状态，供前端在事件流断掉时兜底轮询。
     *
     * @param runId run 标识
     * @return 状态
     */
    public AgentRunStatusResponse status(String runId) {
        AgentRunSnapshot snapshot = gatewayClient.getRun(runId);
        return new AgentRunStatusResponse(
                snapshot.runId(), snapshot.tripId(), snapshot.status(), snapshot.errorCode(), snapshot.message());
    }

    /**
     * 取 run 的完整成稿，供前端在 run 结束后渲染行程。
     *
     * <p>与 {@link #status} 分开的理由：状态接口被前端高频轮询，成稿可能几十 KB，
     * 混在一起会让每次轮询都搬一遍行程。</p>
     *
     * <p>agent 的 run 台账是进程内的，服务一重启旧 run 就查不到了。这种情况下不再
     * 直接回 404，而是按 tripId 回查 {@code itineraries} 里落库的成稿：数据本来就在，
     * 让界面能打开历史行程，不依赖 agent 是否活着。</p>
     *
     * @param tripId 行程 ID，回查落库成稿时用
     * @param runId run 标识
     * @param userId 当前用户 ID，限定只能取自己的行程
     * @return 成稿载荷
     */
    public AgentItineraryResponse itinerary(String tripId, String runId, long userId) {
        try {
            AgentItineraryResponse response = gatewayClient.getItinerary(runId).toResponse(runId);
            if (response.itinerary() != null) {
                return response;
            }
            // agent 认得这个 run，但手上没有成稿（no_itinerary）：库里可能有更早定稿的版本
            return storedItinerary(tripId, runId, userId).orElse(response);
        } catch (BusinessException exception) {
            ErrorCode code = exception.errorCode();
            if (code != ErrorCode.RESOURCE_NOT_FOUND && code != ErrorCode.AGENT_SERVICE_UNREACHABLE) {
                throw exception;
            }
            // run 不存在 / agent 不可达：退回库里那一版，查不到再按原样抛
            return storedItinerary(tripId, runId, userId).orElseThrow(() -> exception);
        }
    }

    /**
     * 从业务库取最近一版落库的成稿。
     *
     * <p>runId 原样带回给前端：历史页拿它去拉轨迹、知识库命中时行为不变，
     * 那几处本来就查不到东西，不该因为成稿兜底而多出一个莫名其妙的 ID。</p>
     *
     * @param tripId 行程 ID
     * @param runId run 标识
     * @param userId 当前用户 ID
     * @return 成稿；库里没有或解析失败时为空
     */
    private Optional<AgentItineraryResponse> storedItinerary(String tripId, String runId, long userId) {
        if (tripId == null || tripId.isBlank() || userId <= 0) {
            return Optional.empty();
        }
        // 优先用 agent 原文：规划页的渲染结构就是 snake_case，改回 camelCase 会丢 days[].segments
        String json = planningSessionMapper.findAgentPayload(userId, tripId);
        if (json == null || json.isBlank()) {
            json = planningSessionMapper.findLatestItineraryJson(userId, tripId);
        }
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            // status 用 completed：前端据此判断成稿可用，链路已经结束才会落库
            return Optional.of(new AgentItineraryResponse(runId, "completed", node, "", 0));
        } catch (JsonProcessingException exception) {
            log.warn("落库行程 JSON 解析失败 trip={}：{}", tripId, exception.getMessage());
            return Optional.empty();
        }
    }

    /**
     * 取 run 用到的知识库节点，供历史会话回放右栏。
     *
     * @param runId run 标识
     * @return {calls, available, hits[]}
     */
    public Map<String, Object> knowledge(String runId) {
        return gatewayClient.getKnowledge(runId);
    }

    /**
     * 手动改稿后重排：增删景点、调整顺序、换酒店。
     *
     * @param runId run 标识
     * @param request 改完之后的每日安排与目标酒店
     * @return 重排后的成稿
     */
    public AgentItineraryResponse rework(String runId, ReworkItineraryRequest request) {
        return gatewayClient.reworkItinerary(runId, request.days(), request.hotel()).toResponse(runId);
    }

    /**
     * 推导 LangGraph 的 thread_id。
     *
     * @param tripId 行程 ID
     * @param conversationId 前端会话 ID，可为空
     * @return thread_id
     */
    private String threadIdOf(String tripId, String conversationId) {
        return conversationId == null || conversationId.isBlank() ? "trip:" + tripId : conversationId;
    }
}
