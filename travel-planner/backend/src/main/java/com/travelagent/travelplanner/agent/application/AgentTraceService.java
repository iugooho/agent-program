package com.travelagent.travelplanner.agent.application;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.travelagent.travelplanner.agent.infrastructure.persistence.AgentTraceMapper;
import com.travelagent.travelplanner.agent.infrastructure.persistence.AgentTraceRecord;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 把 Agent 事件落成 {@code agent_traces} 的一行。
 *
 * <p>幂等不靠内存 Set：表上有 {@code (run_id, agent_name, round)} 唯一键，
 * 重复事件插入会抛 {@link DuplicateKeyException}，这里吞掉当作"已经记过"。
 * 这样多实例部署、进程重启都不会写出两行。</p>
 *
 * <p>只认 {@code agent.result}：它有 status / digest / ms / reason 四个字段，
 * 正好对上表结构；{@code step.start} 缺结果信息，{@code step.end} 丢状态，都不如它完整。</p>
 */
@Service
public class AgentTraceService {

    private static final Logger log = LoggerFactory.getLogger(AgentTraceService.class);

    /** error_msg 列宽。 */
    private static final int MAX_ERROR_LEN = 512;

    /** output_digest 列宽（CHAR(16)）。 */
    private static final int MAX_DIGEST_LEN = 16;

    /** agent_name 列宽。 */
    private static final int MAX_AGENT_LEN = 64;

    /** output_text 列宽。 */
    private static final int MAX_OUTPUT_LEN = 1000;

    /** 轨迹类型：图节点。 */
    private static final String KIND_AGENT = "agent";

    /** 轨迹类型：一次工具调用。 */
    private static final String KIND_TOOL = "tool";

    private final AgentTraceMapper agentTraceMapper;

    /**
     * 构造服务。
     *
     * @param agentTraceMapper 轨迹表访问入口
     */
    public AgentTraceService(AgentTraceMapper agentTraceMapper) {
        this.agentTraceMapper = agentTraceMapper;
    }

    /**
     * 记录一个 Agent 的执行结果。
     *
     * @param tripId 行程标识
     * @param runId run 标识
     * @param event 事件载荷（{@code agent.result}）
     * @return true 表示新写入；false 表示重复事件或字段不全，已忽略
     */
    public boolean recordAgentResult(String tripId, String runId, Map<String, Object> event) {
        if (runId == null || runId.isBlank() || tripId == null || tripId.isBlank()) {
            log.warn("轨迹缺少 tripId/runId，跳过");
            return false;
        }
        String agent = text(event.get("agent"));
        if (agent.isBlank()) {
            log.warn("轨迹事件没有 agent 字段，跳过 run={}", runId);
            return false;
        }

        AgentTraceRecord record = new AgentTraceRecord();
        record.setRunId(runId);
        record.setTripId(tripId);
        record.setKind(KIND_AGENT);
        record.setAgentName(cut(agent, MAX_AGENT_LEN));
        record.setRound(Math.max(1, intOf(event.get("round"), 1)));
        record.setStatus(cut(statusOf(event), 16));
        record.setDurationMs(Math.max(0, intOf(event.get("ms"), 0)));
        record.setOutputDigest(cut(text(event.get("digest")), MAX_DIGEST_LEN));
        // 正文只留摘要：调试台看得懂"这一步产出了什么"就够，整份 draft 进库会把表撑爆
        record.setOutputText(cut(text(event.get("output")), MAX_OUTPUT_LEN));
        // degraded 也算"没干净完成"，把原因留下，否则排查时只看到 status 看不出为什么
        record.setErrorMsg(cut(text(event.get("reason")), MAX_ERROR_LEN));

        try {
            agentTraceMapper.insert(record);
            return true;
        } catch (DuplicateKeyException duplicate) {
            log.debug("轨迹已存在，按唯一键幂等忽略 run={} agent={} round={}",
                    runId, record.getAgentName(), record.getRound());
            return false;
        }
    }

    /**
     * 记录一次工具调用。
     *
     * <p>Agent 级轨迹只能说"这一步做完了"，看不出慢在哪、拿什么去查的。
     * 工具轨迹把工具名、入参摘要、耗时、结果摘要单独记一行，调试台按时间线穿插展示。</p>
     *
     * @param tripId 行程标识
     * @param runId run 标识
     * @param event 事件载荷（{@code tool.result}）
     * @return true 表示新写入；false 表示重复事件或字段不全，已忽略
     */
    public boolean recordToolResult(String tripId, String runId, Map<String, Object> event) {
        if (runId == null || runId.isBlank() || tripId == null || tripId.isBlank()) {
            log.warn("工具轨迹缺少 tripId/runId，跳过");
            return false;
        }
        String tool = text(event.get("agent"));
        if (tool.isBlank()) {
            log.warn("工具轨迹事件没有 agent 字段，跳过 run={}", runId);
            return false;
        }

        AgentTraceRecord record = new AgentTraceRecord();
        record.setRunId(runId);
        record.setTripId(tripId);
        record.setKind(KIND_TOOL);
        record.setAgentName(cut(tool, MAX_AGENT_LEN));
        record.setRound(Math.max(1, intOf(event.get("round"), 1)));
        record.setStatus(cut(statusOf(event), 16));
        record.setDurationMs(Math.max(0, intOf(event.get("ms"), 0)));
        record.setOutputDigest(cut(text(event.get("digest")), MAX_DIGEST_LEN));
        // 入参和结果拼一行：只留结果的话，看不出"它其实是拿错参数查出来的"
        String args = text(event.get("args"));
        String output = text(event.get("output"));
        String body = args.isBlank() ? output : args + " → " + output;
        record.setOutputText(cut(body, MAX_OUTPUT_LEN));
        record.setErrorMsg(cut(text(event.get("reason")), MAX_ERROR_LEN));

        try {
            agentTraceMapper.insert(record);
            return true;
        } catch (DuplicateKeyException duplicate) {
            log.debug("工具轨迹已存在，按唯一键幂等忽略 run={} tool={} round={}",
                    runId, record.getAgentName(), record.getRound());
            return false;
        }
    }

    /**
     * 查一个 run 的全部轨迹，按写入顺序返回。
     *
     * <p>只读接口，给调试台看"这次是哪个 Agent 慢了、哪个降级了"。
     * 按 {@code create_time, id} 排序：同一毫秒插入的多行靠自增主键定序，避免顺序抖动。</p>
     *
     * @param runId run 标识
     * @return 轨迹视图列表；run 不存在时为空列表
     */
    public List<AgentTraceView> listByRun(String runId) {
        if (runId == null || runId.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "runId 不能为空");
        }
        return agentTraceMapper.selectList(new QueryWrapper<AgentTraceRecord>()
                        .eq("run_id", runId)
                        .orderByAsc("create_time")
                        .orderByAsc("id"))
                .stream()
                .map(this::toView)
                .toList();
    }

    /**
     * 查一个行程的全部轨迹，按写入顺序返回。
     *
     * <p>调试台按"行程"看，而不是按 run：同一次规划的续跑会换 runId，
     * 但用户关心的是"这趟行程被智能体折腾了几轮"。表上有 {@code idx_trace_trip} 支撑。</p>
     *
     * @param tripId 行程标识
     * @return 轨迹视图列表；行程没有轨迹时为空列表
     */
    public List<AgentTraceView> listByTrip(String tripId) {
        if (tripId == null || tripId.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "tripId 不能为空");
        }
        return agentTraceMapper.selectList(new QueryWrapper<AgentTraceRecord>()
                        .eq("trip_id", tripId)
                        .orderByAsc("create_time")
                        .orderByAsc("id"))
                .stream()
                .map(this::toView)
                .toList();
    }

    /**
     * 回放一条轨迹：给出这一条本身，外加它所在 run 的完整时间线。
     *
     * <p>"回放"不是重跑模型（重跑会再花一次 token，且输入早已变化），而是把当时
     * 每个 Agent 的耗时、状态、降级原因和输出摘要按原顺序摆出来，让人复盘"哪一步慢、哪一步降级"。</p>
     *
     * @param traceId 轨迹主键
     * @return 回放视图（目标轨迹 + 同 run 时间线）
     */
    public AgentReplayView replay(long traceId) {
        AgentTraceRecord target = agentTraceMapper.selectById(traceId);
        if (target == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "轨迹不存在");
        }
        List<AgentTraceView> timeline = target.getRunId() == null
                ? List.of(toView(target))
                : listByRun(target.getRunId());
        return new AgentReplayView(toView(target), timeline, text(target.getTripId()), text(target.getRunId()));
    }

    /**
     * 实体转视图，把 null 归一成空串。
     *
     * @param record 实体
     * @return 视图
     */
    private AgentTraceView toView(AgentTraceRecord record) {
        return new AgentTraceView(
                record.getId(),
                record.getTripId() == null ? "" : record.getTripId(),
                record.getRunId() == null ? "" : record.getRunId(),
                record.getKind() == null ? KIND_AGENT : record.getKind(),
                record.getAgentName(),
                record.getRound() == null ? 0 : record.getRound(),
                record.getStatus() == null ? "" : record.getStatus(),
                record.getDurationMs() == null ? 0 : record.getDurationMs(),
                record.getOutputDigest() == null ? "" : record.getOutputDigest(),
                record.getOutputText() == null ? "" : record.getOutputText(),
                record.getErrorMsg() == null ? "" : record.getErrorMsg(),
                record.getCreateTime());
    }

    /**
     * 状态取值：优先用事件里的 status，降级时按 degraded 兜底。
     *
     * @param event 事件载荷
     * @return 落库状态
     */
    private String statusOf(Map<String, Object> event) {
        String status = text(event.get("status"));
        if (!status.isBlank()) {
            return status;
        }
        return Boolean.TRUE.equals(event.get("degraded")) ? "degraded" : "ok";
    }

    /**
     * 安全取字符串：JSON 里可能是 null、数字或嵌套对象，统一转成文本。
     *
     * @param value 原值
     * @return 文本，null 转空串
     */
    private String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * 安全取整数：模型/事件里可能是字符串或浮点。
     *
     * @param value 原值
     * @param fallback 取不到时的默认值
     * @return 整数
     */
    private int intOf(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /**
     * 按列宽截断，避免一次脏事件把整条 insert 打回。
     *
     * @param value 原文
     * @param max 列宽
     * @return 截断后的文本
     */
    private String cut(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    /**
     * 轨迹视图：调试台需要的字段，别把整行实体扔出去。
     *
     * <p>{@code id} 是回放接口的入参（traceId），{@code outputText} 是那一步的输出摘要正文。</p>
     *
     * @param id 轨迹主键（traceId）
     * @param tripId 行程标识
     * @param runId run 标识
     * @param kind 轨迹类型（agent / tool）
     * @param agentName Agent 名或工具名
     * @param round 轮次
     * @param status 状态
     * @param durationMs 耗时毫秒
     * @param outputDigest 输出指纹
     * @param outputText 输出摘要正文
     * @param errorMsg 错误或降级原因
     * @param createTime 写入时间
     */
    public record AgentTraceView(
            @JsonProperty("id") Long id,
            @JsonProperty("tripId") String tripId,
            @JsonProperty("runId") String runId,
            @JsonProperty("kind") String kind,
            @JsonProperty("agentName") String agentName,
            @JsonProperty("round") int round,
            @JsonProperty("status") String status,
            @JsonProperty("durationMs") int durationMs,
            @JsonProperty("outputDigest") String outputDigest,
            @JsonProperty("outputText") String outputText,
            @JsonProperty("errorMsg") String errorMsg,
            @JsonProperty("createTime") LocalDateTime createTime) {
    }

    /**
     * 回放视图：一条目标轨迹 + 它所在 run 的完整时间线。
     *
     * @param trace 目标轨迹
     * @param timeline 同 run 的全部轨迹，按写入顺序
     * @param tripId 行程标识
     * @param runId run 标识
     */
    public record AgentReplayView(
            @JsonProperty("trace") AgentTraceView trace,
            @JsonProperty("timeline") List<AgentTraceView> timeline,
            @JsonProperty("tripId") String tripId,
            @JsonProperty("runId") String runId) {
    }
}
