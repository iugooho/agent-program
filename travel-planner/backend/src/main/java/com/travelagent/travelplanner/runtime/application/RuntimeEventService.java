package com.travelagent.travelplanner.runtime.application;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.common.logging.SensitiveDataMasker;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventIds;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.JavaToolCallSnapshot;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeAlertRow;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeEventPage;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeEventQuery;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeEventView;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeGroupRow;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeRunSummary;
import com.travelagent.travelplanner.runtime.infrastructure.persistence.RuntimeEventMapper;
import com.travelagent.travelplanner.runtime.infrastructure.persistence.RuntimeEventRecord;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 统一运行事件的写入与查询。
 *
 * <p>写入有两条链路：</p>
 * <ul>
 *   <li>Python agent_core：{@code agent.result}/{@code tool.result} 帧经
 *       {@code AgentRunEventService} 调 {@link #recordAgentStep}/{@link #recordToolCall}；</li>
 *   <li>Java 原生工具：{@code ToolInvocationService} 落完 {@code tool_calls} 后调
 *       {@link #recordJavaToolCall}。</li>
 * </ul>
 * <p>查询统一走 {@code runtime_events}，后台“运行日志”一个接口看全量，
 * 并通过 traceId/toolCallId/requestId/runId/tripId 与轨迹、工具明细互相跳转。</p>
 *
 * <p>所有写入都是 best-effort：运行事件是观测面，落库失败只记 warn，不能反过来打断
 * 智能体主流程或工具调用。</p>
 */
@Service
public class RuntimeEventService {

    private static final Logger log = LoggerFactory.getLogger(RuntimeEventService.class);

    /** 来源链路标识。 */
    public static final String SOURCE_PYTHON_AGENT = "PYTHON_AGENT";
    public static final String SOURCE_JAVA_TOOL = "JAVA_TOOL";

    /** 事件类型。 */
    public static final String TYPE_AGENT_STEP = "AGENT_STEP";
    public static final String TYPE_TOOL_CALL = "TOOL_CALL";

    /** 分组维度白名单：前端传 groupBy，只允许映射到这些列，杜绝 SQL 拼接注入。 */
    private static final Map<String, String> GROUP_COLUMNS = Map.of(
            "toolName", "tool_name",
            "reasonCode", "reason_code",
            "agentName", "agent_name",
            "eventSource", "event_source",
            "status", "status");

    private static final Set<String> KNOWN_STATUS = Set.of("ok", "degraded", "failed", "timeout", "success");

    private final RuntimeEventMapper mapper;

    /**
     * 构造服务。
     *
     * @param mapper 运行事件 Mapper
     */
    public RuntimeEventService(RuntimeEventMapper mapper) {
        this.mapper = mapper;
    }

    // ============================ 写入 ============================

    /**
     * 记录一个 Python Agent 节点步骤（agent.result 帧）。
     *
     * @param tripId 行程 ID
     * @param runId run ID
     * @param event 事件载荷
     * @param traceId 已落库的 agent_traces 主键，可为 null
     */
    public void recordAgentStep(String tripId, String runId, Map<String, Object> event, Long traceId) {
        try {
            RuntimeEventRecord record = fromPython(tripId, runId, event, traceId, false);
            insertBestEffort(record);
        } catch (RuntimeException ex) {
            log.warn("运行事件(Agent步骤)写入失败 run={}：{}", runId, ex.getMessage());
        }
    }

    /**
     * 记录一次 Python 工具调用（tool.result 帧，含 get_city_weather 等采集工具）。
     *
     * @param tripId 行程 ID
     * @param runId run ID
     * @param event 事件载荷
     * @param traceId 已落库的 agent_traces 主键，可为 null
     */
    public void recordToolCall(String tripId, String runId, Map<String, Object> event, Long traceId) {
        try {
            RuntimeEventRecord record = fromPython(tripId, runId, event, traceId, true);
            insertBestEffort(record);
        } catch (RuntimeException ex) {
            log.warn("运行事件(工具调用)写入失败 run={}：{}", runId, ex.getMessage());
        }
    }

    /**
     * 记录一次 Java 原生工具调用（tool_calls 落库后）。
     *
     * @param snapshot 工具调用快照
     */
    public void recordJavaToolCall(JavaToolCallSnapshot snapshot) {
        if (snapshot == null || snapshot.toolCallId() == null) {
            return;
        }
        try {
            RuntimeEventRecord record = new RuntimeEventRecord();
            record.setEventId("java-tool-" + snapshot.toolCallId());
            record.setEventSource(SOURCE_JAVA_TOOL);
            record.setEventType(TYPE_TOOL_CALL);
            record.setStatus(normalizeStatus(snapshot.status(), snapshot.degraded()));
            record.setUserId(snapshot.userId());
            record.setToolCallId(snapshot.toolCallId());
            record.setRequestId(snapshot.requestId());
            record.setToolName(snapshot.toolName());
            record.setAttempt(1);
            record.setDurationMs(Math.max(0, snapshot.costMs()));
            String reasonCode = blankToNull(snapshot.degradeReason());
            record.setReasonCode(reasonCode != null ? reasonCode : deriveReasonCode(record.getStatus(),
                    snapshot.errorMessage(), null));
            record.setReasonText(maskedTruncate(
                    joinText(snapshot.degradeReason(), snapshot.errorMessage()), 512));
            record.setErrorCode(blankToNull(snapshot.degradeReason()));
            record.setDetail(maskedTruncate(joinText("args=" + snapshot.requestParam(),
                    "response=" + snapshot.responseBody()), 1000));
            insertBestEffort(record);
        } catch (RuntimeException ex) {
            log.warn("运行事件(Java工具)写入失败 toolCallId={}：{}", snapshot.toolCallId(), ex.getMessage());
        }
    }

    private void insertBestEffort(RuntimeEventRecord record) {
        if (record.getEventId() != null) {
            // 重复投递（同一 event_id）直接忽略，不抛异常打断主流程
            Long exists = mapper.selectCount(new QueryWrapper<RuntimeEventRecord>()
                    .eq("event_id", record.getEventId()));
            if (exists != null && exists > 0) {
                return;
            }
        }
        mapper.insert(record);
    }

    private RuntimeEventRecord fromPython(String tripId, String runId, Map<String, Object> event,
                                          Long traceId, boolean tool) {
        RuntimeEventRecord record = new RuntimeEventRecord();
        record.setEventId(RuntimeEventIds.eventId(runId, event));
        record.setEventSource(SOURCE_PYTHON_AGENT);
        record.setEventType(tool ? TYPE_TOOL_CALL : TYPE_AGENT_STEP);
        String rawStatus = asString(event.get("status"));
        boolean degraded = rawStatus.toLowerCase().contains("degrad");
        record.setStatus(normalizeStatus(rawStatus, degraded));
        record.setRunId(blankToNull(runId));
        record.setTripId(blankToNull(tripId));
        record.setUserId(asLongOrNull(event.get("user_id")));
        record.setTraceId(traceId);
        record.setRequestId(blankToNull(asString(event.get("request_id"))));
        String name = asString(event.get("agent"));
        if (tool) {
            record.setToolName(blankToNull(name));
        } else {
            record.setAgentName(blankToNull(name));
        }
        record.setRound(asIntOrNull(event.get("round")));
        record.setSeq(RuntimeEventIds.seqOf(event));
        record.setAttempt(asIntOrDefault(event.get("attempt"), 1));
        String explicitReasonCode = blankToNull(asString(event.get("reason_code")));
        String reasonText = maskedTruncate(asString(event.get("reason")), 512);
        record.setReasonCode(explicitReasonCode != null
                ? explicitReasonCode
                : deriveReasonCode(record.getStatus(), reasonText, null));
        record.setReasonText(reasonText);
        record.setErrorCode(blankToNull(asString(event.get("error_code"))));
        record.setSourceName(blankToNull(asString(event.get("source"))));
        record.setFallbackAction(blankToNull(asString(event.get("fallback_action"))));
        record.setCity(blankToNull(asString(event.get("city"))));
        record.setAdcode(blankToNull(asString(event.get("adcode"))));
        record.setDurationMs((int) Math.min(Integer.MAX_VALUE, Math.max(0, asLong(event.get("ms")))));
        record.setDetail(buildPythonDetail(event, tool));
        return record;
    }

    private String buildPythonDetail(Map<String, Object> event, boolean tool) {
        if (tool) {
            return maskedTruncate(joinText("args=" + asString(event.get("args")),
                    "output=" + asString(event.get("output"))), 1000);
        }
        return maskedTruncate(asString(event.get("output")), 1000);
    }

    // ============================ 查询 ============================

    /**
     * 分页查询运行事件。
     *
     * @param query 查询条件
     * @return 分页结果
     */
    public RuntimeEventPage page(RuntimeEventQuery query) {
        RuntimeEventQuery q = query == null ? new RuntimeEventQuery(
                null, null, null, null, null, null, null, null, null, null, null, null, null, 1, 20) : query;
        QueryWrapper<RuntimeEventRecord> wrapper = buildWrapper(q);
        long total = mapper.selectCount(wrapper);
        List<RuntimeEventRecord> records = mapper.selectList(wrapper
                .orderByDesc("id")
                .last("LIMIT " + q.offset() + "," + q.safeSize()));
        return new RuntimeEventPage(records.stream().map(RuntimeEventService::toView).toList(),
                total, q.safePage(), q.safeSize());
    }

    /**
     * 单条事件详情。
     *
     * @param id 主键
     * @return 事件视图
     */
    public RuntimeEventView detail(long id) {
        RuntimeEventRecord record = mapper.selectById(id);
        if (record == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "运行事件不存在");
        }
        return toView(record);
    }

    /**
     * 同一 run 的完整时间线（有 seq 时按 seq，缺失时按主键兜底）。
     *
     * @param runId run ID
     * @return 事件列表
     */
    public List<RuntimeEventView> timeline(String runId) {
        if (runId == null || runId.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "runId 不能为空");
        }
        List<RuntimeEventRecord> records = mapper.selectList(new QueryWrapper<RuntimeEventRecord>()
                .eq("run_id", runId)
                .orderByAsc("seq IS NULL")
                .orderByAsc("seq")
                .orderByAsc("id"));
        return records.stream().map(RuntimeEventService::toView).toList();
    }

    /**
     * 最近运行列表。
     *
     * @param limit 条数
     * @param keyword runId/tripId 关键字
     * @return 运行汇总
     */
    public List<RuntimeRunSummary> recentRuns(int limit, String keyword) {
        int safeLimit = limit <= 0 ? 20 : Math.min(100, limit);
        return mapper.selectRecentRuns(safeLimit, blankToNull(keyword));
    }

    /**
     * 按维度分组统计。
     *
     * @param query 筛选条件
     * @param groupBy 维度：toolName/reasonCode/agentName/eventSource/status
     * @return 分组行
     */
    public List<RuntimeGroupRow> groups(RuntimeEventQuery query, String groupBy) {
        String column = GROUP_COLUMNS.getOrDefault(groupBy, "tool_name");
        RuntimeEventQuery q = query == null ? emptyQuery() : query;
        return mapper.selectGroups(column, q.from(), q.to(), q.userId(), q.tripId(), q.runId(),
                q.agentName(), q.toolName(), q.status(), q.eventType(), q.eventSource(),
                q.reasonCode(), q.degraded(), q.keyword());
    }

    /**
     * 查询短时间窗口内重复出现的异常工具，作为后台运行告警。
     *
     * @param windowMinutes 时间窗口，限制在 1..1440 分钟
     * @param threshold 最少异常次数，限制在 1..100
     * @return 告警行
     */
    public List<RuntimeAlertRow> alerts(int windowMinutes, int threshold) {
        int safeWindow = Math.max(1, Math.min(1440, windowMinutes));
        int safeThreshold = Math.max(1, Math.min(100, threshold));
        return mapper.selectAlerts(LocalDateTime.now().minusMinutes(safeWindow), safeThreshold);
    }

    private QueryWrapper<RuntimeEventRecord> buildWrapper(RuntimeEventQuery q) {
        QueryWrapper<RuntimeEventRecord> wrapper = new QueryWrapper<>();
        if (q.from() != null) {
            wrapper.ge("create_time", q.from());
        }
        if (q.to() != null) {
            wrapper.le("create_time", q.to());
        }
        if (q.userId() != null) {
            wrapper.eq("user_id", q.userId());
        }
        if (hasText(q.tripId())) {
            wrapper.eq("trip_id", q.tripId().trim());
        }
        if (hasText(q.runId())) {
            wrapper.eq("run_id", q.runId().trim());
        }
        if (hasText(q.agentName())) {
            wrapper.eq("agent_name", q.agentName().trim());
        }
        if (hasText(q.toolName())) {
            wrapper.eq("tool_name", q.toolName().trim());
        }
        if (hasText(q.status())) {
            wrapper.eq("status", q.status().trim().toLowerCase());
        }
        if (hasText(q.eventType())) {
            wrapper.eq("event_type", q.eventType().trim().toUpperCase());
        }
        if (hasText(q.eventSource())) {
            wrapper.eq("event_source", q.eventSource().trim().toUpperCase());
        }
        if (hasText(q.reasonCode())) {
            wrapper.eq("reason_code", q.reasonCode().trim());
        }
        if (Boolean.TRUE.equals(q.degraded())) {
            wrapper.eq("status", "degraded");
        }
        if (hasText(q.keyword())) {
            String like = "%" + q.keyword().trim() + "%";
            wrapper.and(w -> w.like("reason_text", like)
                    .or().like("error_code", like)
                    .or().like("tool_name", like)
                    .or().like("agent_name", like)
                    .or().like("run_id", like)
                    .or().like("trip_id", like));
        }
        return wrapper;
    }

    // ============================ 映射与工具 ============================

    private static RuntimeEventView toView(RuntimeEventRecord r) {
        return new RuntimeEventView(
                r.getId(), r.getEventId(), r.getEventSource(), r.getEventType(), r.getStatus(),
                r.getRunId(), r.getTripId(), r.getUserId(), r.getTraceId(), r.getToolCallId(),
                r.getRequestId(), r.getAgentName(), r.getToolName(), r.getRound(), r.getSeq(),
                r.getAttempt(), r.getReasonCode(), r.getReasonText(), r.getErrorCode(),
                r.getSourceName(), r.getFallbackAction(), r.getCity(), r.getAdcode(),
                r.getDurationMs(), r.getDetail(), r.getCreateTime());
    }

    private static RuntimeEventQuery emptyQuery() {
        return new RuntimeEventQuery(null, null, null, null, null, null, null, null, null, null,
                null, null, null, 1, 20);
    }

    /**
     * 把各种上游状态写法统一成 ok/degraded/failed/timeout。
     *
     * @param raw 原始状态
     * @param degraded 调用方已知的降级标记
     * @return 规范化状态
     */
    static String normalizeStatus(String raw, boolean degraded) {
        String value = raw == null ? "" : raw.trim().toLowerCase();
        if (value.contains("timeout")) {
            return "timeout";
        }
        if (degraded || value.contains("degrad")) {
            return "degraded";
        }
        if (value.contains("fail") || value.contains("error")) {
            return "failed";
        }
        if (value.contains("success") || value.contains("ok") || value.isBlank()) {
            return "ok";
        }
        return KNOWN_STATUS.contains(value) ? value : "ok";
    }

    /**
     * 上游没给结构化原因码时，按状态与原因文本粗分一类，保证后台能按原因聚合。
     *
     * @param status 规范化状态
     * @param reasonText 原因文本
     * @param explicit 显式原因码（可空）
     * @return 原因码
     */
    static String deriveReasonCode(String status, String reasonText, String explicit) {
        if (hasText(explicit)) {
            return explicit.trim();
        }
        String text = reasonText == null ? "" : reasonText.toLowerCase();
        if ("timeout".equals(status) || text.contains("超时") || text.contains("timeout")) {
            return "TIMEOUT";
        }
        if ("degraded".equals(status)) {
            if (text.contains("空") || text.contains("empty") || text.contains("无数据")
                    || text.contains("no data") || text.contains("无结果")) {
                return "EMPTY_RESULT";
            }
            if (text.contains("限流") || text.contains("rate limit") || text.contains("429")) {
                return "RATE_LIMIT";
            }
            if (text.contains("鉴权") || text.contains("unauthorized") || text.contains("401")
                    || text.contains("403") || text.contains("key")) {
                return "AUTH_ERROR";
            }
            if (text.contains("网络") || text.contains("network") || text.contains("connect")
                    || text.contains("连接")) {
                return "NETWORK_ERROR";
            }
            return "DEGRADED";
        }
        if ("failed".equals(status)) {
            return "TOOL_ERROR";
        }
        return null;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String blankToNull(String value) {
        return hasText(value) ? value.trim() : null;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        String collapsed = value.replaceAll("\\s+", " ").trim();
        return collapsed.length() <= max ? collapsed : collapsed.substring(0, max);
    }

    private static String maskedTruncate(String value, int max) {
        return truncate(SensitiveDataMasker.mask(value), max);
    }

    private static String joinText(String first, String second) {
        if (first == null || first.isBlank()) {
            return second;
        }
        if (second == null || second.isBlank()) {
            return first;
        }
        return first + "；" + second;
    }

    private static String asString(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return value == null ? 0L : Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static Long asLongOrNull(Object value) {
        if (value == null || String.valueOf(value).isBlank()) {
            return null;
        }
        return asLong(value);
    }

    private static Integer asIntOrNull(Object value) {
        if (value == null || String.valueOf(value).isBlank()) {
            return null;
        }
        return (int) asLong(value);
    }

    private static int asIntOrDefault(Object value, int fallback) {
        Integer parsed = asIntOrNull(value);
        return parsed == null ? fallback : parsed;
    }

    /** 供控制器在缺省时间窗时取“今天零点”。 */
    public static LocalDateTime todayStart() {
        return LocalDateTime.now().toLocalDate().atStartOfDay();
    }
}
