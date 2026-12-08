package com.travelagent.travelplanner.tool.application;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.common.request.RequestContext;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.TravelTool;
import com.travelagent.travelplanner.runtime.application.RuntimeEventService;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.JavaToolCallSnapshot;
import com.travelagent.travelplanner.tool.api.dto.EvidenceItemResponse;
import com.travelagent.travelplanner.tool.api.dto.PageResponse;
import com.travelagent.travelplanner.tool.api.dto.ToolCallItemResponse;
import com.travelagent.travelplanner.tool.infrastructure.persistence.ToolCallMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 工具调用的统一入口：执行、记录、落证据、降级。
 *
 * <p>《需求文档》要求"tool_calls 与 source_evidences 与业务操作同事务提交，保证可审计"，
 * 因此唯一写入口在这里，且标注 {@code @Transactional}。所有降级都在这里收敛成
 * {@link ToolResult}，不向上抛异常——工具层对智能体承诺"永远返回结构，失败只是降级"。</p>
 */
@Service
public class ToolInvocationService {

    private static final Logger log = LoggerFactory.getLogger(ToolInvocationService.class);

    private static final int MAX_EVIDENCE_BATCH = 50;

    /** 日志字段里出现这些字符就加双引号，与 C 的 {@code _NEEDS_QUOTE} 一致。 */
    private static final Pattern NEEDS_QUOTE = Pattern.compile("[\\s，。；：、！？（）【】「」]");

    private final ToolRegistry registry;
    private final ToolExecutionGuard guard;
    private final ToolCallMapper toolCallMapper;

    /** 统一运行事件：Java 工具调用同步写一份到 runtime_events，后台运行日志才能看到。 */
    private final RuntimeEventService runtimeEventService;

    /**
     * 构造工具调用服务。
     *
     * @param registry 工具注册表
     * @param guard 熔断与限流
     * @param toolCallMapper 调用记录持久化
     * @param runtimeEventService 统一运行事件写入
     */
    public ToolInvocationService(
            ToolRegistry registry,
            ToolExecutionGuard guard,
            ToolCallMapper toolCallMapper,
            RuntimeEventService runtimeEventService) {
        this.registry = registry;
        this.guard = guard;
        this.toolCallMapper = toolCallMapper;
        this.runtimeEventService = runtimeEventService;
    }

    /**
     * 执行一次工具调用并落库。
     *
     * @param context 调用上下文
     * @param request 工具请求对象
     * @param <Q> 请求类型
     * @param <R> 响应类型
     * @return 工具结果，永不抛业务异常
     */
    @Transactional(rollbackFor = Exception.class)
    public <Q, R> ToolResult<R> invoke(ToolInvocationContext context, Q request) {
        TravelTool<Q, R> tool = requireTool(context.toolName());
        long started = System.nanoTime();
        ToolResult<R> result;
        try {
            result = tool.execute(request);
            if (result == null) {
                result = ToolResult.degraded(null, degradedProvenance(
                        context.toolName(), com.travelagent.travelplanner.domain.tool.ToolDegradeReason.SOURCE_ERROR),
                        List.of("工具返回空结果"));
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("工具执行异常，按降级返回: tool={}, cause={}", context.toolName(), ex.getMessage());
            result = ToolResult.degraded(
                    null,
                    degradedProvenance(context.toolName(),
                            com.travelagent.travelplanner.domain.tool.ToolDegradeReason.SOURCE_ERROR),
                    List.of("工具执行失败：" + safeMessage(ex)));
        }
        int costMs = (int) ((System.nanoTime() - started) / 1_000_000L);
        persist(context, request, result, costMs);
        return result;
    }

    /**
     * 只查询工具定义是否存在，不执行。
     *
     * @param toolName 工具名
     * @return 是否存在
     */
    public boolean supports(String toolName) {
        return registry.contains(toolName);
    }

    /**
     * 列出全部可调用工具名。
     *
     * @return 工具名集合
     */
    public List<String> listToolNames() {
        return List.copyOf(registry.names());
    }

    /**
     * 记录一次工具调用的证据，供业务侧在保存旅行计划后补登。
     *
     * @param context 调用上下文
     * @param provenance 溯源信息
     * @param refType 引用类型
     * @param refId 引用主键
     * @param rawResponse 原始响应摘要
     * @return 落库条数
     */
    @Transactional(rollbackFor = Exception.class)
    public int recordEvidence(
            ToolInvocationContext context,
            ToolProvenance provenance,
            String refType,
            long refId,
            String rawResponse) {
        if (provenance == null) {
            return 0;
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("refType", refType);
        params.put("refId", refId);
        params.put("toolCallId", context.toolCallId());
        params.put("sourceName", provenance.sourceName());
        params.put("sourceUrl", provenance.sourceUrl());
        params.put("queryTime", toTimestamp(provenance.queryTime()));
        params.put("expiresAt", toTimestamp(provenance.expiresAt()));
        params.put("degraded", provenance.degraded());
        params.put("disclaimer", provenance.disclaimer());
        params.put("rawResponse", truncate(rawResponse, 60000));
        return toolCallMapper.insertEvidence(params);
    }

    /**
     * 按引用查询溯源证据。
     *
     * @param refType 引用类型
     * @param refId 引用主键
     * @return 证据列表
     */
    public List<Map<String, Object>> findEvidences(String refType, long refId) {
        return toolCallMapper.findEvidences(refType, refId);
    }

    /**
     * 按引用查询溯源证据，并映射成契约里定义的结构。
     *
     * @param refType 引用类型
     * @param refId 引用主键
     * @return 证据列表
     */
    public List<EvidenceItemResponse> findEvidenceItems(String refType, long refId) {
        return toolCallMapper.findEvidences(refType, refId).stream()
                .map(ToolInvocationService::toEvidenceItem)
                .toList();
    }

    /**
     * 判断某次工具调用是否属于指定用户，用于证据查询的归属校验。
     *
     * @param userId 用户主键
     * @param toolCallId 工具调用主键
     * @return 属于该用户返回 true
     */
    public boolean ownedByUser(long userId, long toolCallId) {
        return toolCallMapper.countOwned(userId, toolCallId) > 0;
    }

    /**
     * 把一次工具调用及其溯源证据挂到行程上。
     *
     * <p>需求文档要求"tool_calls 与 source_evidences 与业务操作同事务提交，保证可审计"。
     * 规划阶段行程主键还不存在，调用记录先按发起人落库，
     * 保存行程后在本方法里补上归属并复制一份 {@code travel_plan} 引用，
     * 全程与保存动作同事务。</p>
     *
     * @param tripId 行程主键
     * @param userId 发起人主键
     * @param toolCallId 工具调用主键，为空表示本次没走工具层
     * @return 复制出的行程证据条数
     */
    @Transactional(rollbackFor = Exception.class)
    public int relinkCallToTrip(long tripId, long userId, Long toolCallId) {
        if (toolCallId == null) {
            return 0;
        }
        try {
            toolCallMapper.bindCallToUser(tripId, userId, toolCallId);
            return toolCallMapper.copyEvidenceToTrip(tripId, toolCallId);
        } catch (RuntimeException ex) {
            log.warn("行程证据关联失败: tripId={}, toolCallId={}, cause={}",
                    tripId, toolCallId, ex.getMessage());
            return 0;
        }
    }

    /**
     * 把一次规划产生的全部工具调用及其证据挂到行程上。
     *
     * @param tripId 行程主键
     * @param userId 发起人主键
     * @param toolCallIds 工具调用主键集合
     * @return 复制出的行程证据总条数
     */
    @Transactional(rollbackFor = Exception.class)
    public int relinkCallsToTrip(long tripId, long userId, List<Long> toolCallIds) {
        if (toolCallIds == null || toolCallIds.isEmpty()) {
            return 0;
        }
        int copied = 0;
        for (Long toolCallId : toolCallIds) {
            copied += relinkCallToTrip(tripId, userId, toolCallId);
        }
        return copied;
    }

    /**
     * 清理某个行程已复制的溯源证据，供重算或重建时使用。
     *
     * @param tripId 行程主键
     * @param refType 引用类型
     * @return 删除条数
     */
    @Transactional(rollbackFor = Exception.class)
    public int clearTripEvidences(long tripId, String refType) {
        return toolCallMapper.deleteEvidencesByRef(tripId, refType);
    }

    /**
     * 按用户分页查询调用记录。
     *
     * @param userId 用户主键
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 记录与总数
     */
    public PageResponse<ToolCallItemResponse> listCalls(long userId, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        List<Map<String, Object>> items = toolCallMapper.findByUser(userId, (safePage - 1) * safeSize, safeSize);
        long total = toolCallMapper.countByUser(userId);
        return new PageResponse<>(toCallItems(items), total, safePage, safeSize);
    }

    /**
     * 管理员视角分页查询全部工具调用记录。
     *
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 记录与总数
     */
    public PageResponse<ToolCallItemResponse> listAllCalls(int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        List<Map<String, Object>> items = toolCallMapper.findAll((safePage - 1) * safeSize, safeSize);
        return new PageResponse<>(toCallItems(items), toolCallMapper.countAll(), safePage, safeSize);
    }

    private void persist(ToolInvocationContext context, Object request, ToolResult<?> result, int costMs) {
        String status = statusOf(result, costMs);
        boolean degraded = result != null && result.isDegraded();
        String requestParam = serialize(request);
        String requestId = RequestContext.currentRequestId();

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("conversationId", context.conversationId());
        params.put("messageId", context.messageId());
        params.put("userId", context.userId());
        params.put("toolName", context.toolName());
        params.put("requestParam", requestParam);
        params.put("responseBody", serialize(summarize(result)));
        params.put("status", status);
        params.put("costMs", costMs);
        params.put("degraded", degraded);
        params.put("degradeReason", degradeReasonOf(result));
        params.put("errorMessage", firstWarning(result));
        params.put("requestId", requestId);
        Long toolCallId = null;
        try {
            toolCallMapper.insertCall(params);
            Object generatedId = params.get("id");
            if (generatedId instanceof Number number) {
                toolCallId = number.longValue();
                if (context.toolCallId() == null) {
                    context.attachToolCallId(toolCallId);
                    persistEvidence(context, result);
                }
            }
        } catch (RuntimeException ex) {
            log.warn("工具调用记录写入失败，不影响业务返回: tool={}, cause={}",
                    context.toolName(), ex.getMessage());
        }
        // 同步写一份统一运行事件，让后台“运行日志”能查到 Java 工具（含降级原因）。
        // 写入失败由 RuntimeEventService 内部吞掉，不影响工具主流程与 tool_calls 明细。
        if (toolCallId != null) {
            runtimeEventService.recordJavaToolCall(new JavaToolCallSnapshot(
                    toolCallId,
                    context.toolName(),
                    context.userId(),
                    requestId,
                    status,
                    costMs,
                    degraded,
                    degradeReasonOf(result),
                    firstWarning(result),
                    requestParam,
                    String.valueOf(params.get("responseBody"))));
        }
        logInvocation(context, status, costMs, degraded, requestParam, requestId);
    }

    /**
     * 打一行结构化的工具调用日志。
     *
     * <p>格式与成员 C 的 {@code agent_core.app.agent_logs} 保持一致：{@code event=} 开头、
     * 空格分隔的 {@code key=value}，带空格或中文标点的值加双引号。这样 A 的统一采集器
     * 只需一套解析规则就能同时吃 Python 与 Java 两边的轨迹。</p>
     *
     * <p>正文不落日志：入参只留长度与 sha256 前 16 位指纹。完整入参在
     * {@code tool_calls.request_param} 里，供审计查询，不进日志文件。</p>
     *
     * <p>级别口径照 C 的规范：成功 INFO，降级或失败 WARN。</p>
     *
     * @param context 调用上下文
     * @param status 调用状态
     * @param costMs 耗时毫秒
     * @param degraded 是否降级
     * @param requestParam 入参序列化结果，仅用于算长度与指纹
     * @param requestId 本次请求的 requestId，用于把日志行与库记录串起来
     */
    private void logInvocation(
            ToolInvocationContext context,
            String status,
            int costMs,
            boolean degraded,
            String requestParam,
            String requestId) {
        // 不在这里按级别提前返回：日志行的级别由状态决定，只查 isInfoEnabled 会把降级调用的
        // WARN 一起吞掉（root 配成 WARN 时 isInfoEnabled 为 false）。交给 log.info/log.warn 自己判。
        String line = "event=tool.call"
                + " tool=" + kv(context.toolName())
                + " status=" + kv(status)
                + " costMs=" + costMs
                + " degraded=" + degraded
                + " userRef=" + (context.userId() == null ? "-" : context.userId())
                + " rowId=" + (context.toolCallId() == null ? "-" : context.toolCallId())
                + " argsChars=" + (requestParam == null ? 0 : requestParam.length())
                + " argsDigest=" + digest(requestParam)
                + " requestId=" + kv(requestId);
        if ("SUCCESS".equals(status) && !degraded) {
            log.info(line);
        } else {
            log.warn(line);
        }
    }

    /**
     * 按 C 的 {@code _kv} 规则拼一个字段：空值写 {@code -}，含空白或中文标点的加双引号。
     *
     * @param value 字段值
     * @return 可直接拼进日志行的字符串
     */
    private static String kv(Object value) {
        if (value == null) {
            return "-";
        }
        String text = String.valueOf(value);
        if (text.isBlank()) {
            return "-";
        }
        return NEEDS_QUOTE.matcher(text).find() ? "\"" + text + "\"" : text;
    }

    /**
     * 算 sha256 前 16 位十六进制指纹，算法与 C 的 {@code _digest} 完全一致。
     *
     * @param text 原文
     * @return 16 位十六进制串；入参为空时返回 {@code -}
     */
    private static String digest(String text) {
        if (text == null) {
            return "-";
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.substring(0, 16);
        } catch (java.security.NoSuchAlgorithmException ex) {
            return "-";
        }
    }

    private void persistEvidence(ToolInvocationContext context, ToolResult<?> result) {
        ToolProvenance provenance = result == null ? null : result.provenance();
        if (provenance == null) {
            return;
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("refType", "tool_call");
        params.put("refId", context.toolCallId());
        params.put("toolCallId", context.toolCallId());
        params.put("sourceName", provenance.sourceName());
        params.put("sourceUrl", provenance.sourceUrl());
        params.put("queryTime", toTimestamp(provenance.queryTime()));
        params.put("expiresAt", toTimestamp(provenance.expiresAt()));
        params.put("degraded", provenance.degraded());
        params.put("disclaimer", provenance.disclaimer());
        params.put("rawResponse", truncate(serialize(summarize(result)), 60000));
        try {
            toolCallMapper.insertEvidence(params);
        } catch (RuntimeException ex) {
            log.warn("溯源证据写入失败: toolCallId={}, cause={}", context.toolCallId(), ex.getMessage());
        }
    }

    private <Q, R> TravelTool<Q, R> requireTool(String toolName) {
        Optional<TravelTool<?, ?>> found = registry.find(toolName);
        if (found.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "未注册的工具：" + toolName);
        }
        @SuppressWarnings("unchecked")
        TravelTool<Q, R> tool = (TravelTool<Q, R>) found.get();
        return tool;
    }

    private static ToolProvenance degradedProvenance(
            String toolName, com.travelagent.travelplanner.domain.tool.ToolDegradeReason reason) {
        return ToolProvenance.degraded("tools:" + toolName, reason, Instant.now());
    }

    private static String statusOf(ToolResult<?> result, int costMs) {
        if (result == null) {
            return "FAILED";
        }
        if (!result.isDegraded()) {
            return "SUCCESS";
        }
        if (result.provenance() != null
                && result.provenance().degradeReason()
                == com.travelagent.travelplanner.domain.tool.ToolDegradeReason.TIMEOUT) {
            return "TIMEOUT";
        }
        if (result.data() == null) {
            return "FAILED";
        }
        return "SUCCESS";
    }

    private static String degradeReasonOf(ToolResult<?> result) {
        if (result == null || result.provenance() == null || result.provenance().degradeReason() == null) {
            return null;
        }
        return result.provenance().degradeReason().name();
    }

    private static String firstWarning(ToolResult<?> result) {
        if (result == null || result.warnings() == null || result.warnings().isEmpty()) {
            return null;
        }
        return truncate(String.join("；", result.warnings()), 500);
    }

    private static Object summarize(ToolResult<?> result) {
        if (result == null) {
            return null;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("provenance", result.provenance());
        payload.put("warnings", result.warnings() == null ? List.of() : result.warnings());
        payload.put("dataPreview", preview(result.data()));
        return payload;
    }

    private static Object preview(Object data) {
        if (data == null) {
            return null;
        }
        if (data instanceof java.util.Collection<?> collection) {
            List<Object> head = new ArrayList<>();
            int index = 0;
            for (Object item : collection) {
                if (index >= MAX_EVIDENCE_BATCH) {
                    break;
                }
                head.add(item);
                index++;
            }
            Map<String, Object> wrapper = new LinkedHashMap<>();
            wrapper.put("size", collection.size());
            wrapper.put("sample", head);
            return wrapper;
        }
        return data;
    }

    private static String serialize(Object value) {
        if (value == null) {
            return "{}";
        }
        return ApiJson.write(value);
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static java.time.LocalDateTime toTimestamp(Instant instant) {
        if (instant == null) {
            return null;
        }
        return java.time.LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    private static String safeMessage(Throwable ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
    }

    /**
     * 把数据库行映射成证据响应。
     *
     * <p>行来自 MyBatis 的 {@code Map}，键名是列名；这里集中做一次转换，
     * 免得每个 Controller 各写一遍 {@code (Long) row.get("id")} 这种强转。</p>
     *
     * @param row 数据库行
     * @return 证据响应
     */
    private static EvidenceItemResponse toEvidenceItem(Map<String, Object> row) {
        return new EvidenceItemResponse(
                longValue(row.get("id")),
                stringValue(row.get("ref_type")),
                longValue(row.get("ref_id")),
                nullableLong(row.get("tool_call_id")),
                stringValue(row.get("source_name")),
                stringValue(row.get("source_url")),
                instantValue(row.get("query_time")),
                instantValue(row.get("expires_at")),
                booleanValue(row.get("degraded")),
                stringValue(row.get("disclaimer")));
    }

    /**
     * 批量映射调用记录。
     *
     * @param rows 数据库行
     * @return 调用记录列表
     */
    private static List<ToolCallItemResponse> toCallItems(List<Map<String, Object>> rows) {
        List<ToolCallItemResponse> items = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            items.add(new ToolCallItemResponse(
                    longValue(row.get("id")),
                    stringValue(row.get("tool_name")),
                    longValue(row.get("user_id")),
                    nullableLong(row.get("conversation_id")),
                    nullableLong(row.get("message_id")),
                    parseJson(row.get("request_param")),
                    stringValue(row.get("status")),
                    (int) longValue(row.get("cost_ms")),
                    booleanValue(row.get("degraded")),
                    stringValue(row.get("degrade_reason")),
                    stringValue(row.get("error_message")),
                    stringValue(row.get("request_id")),
                    instantValue(row.get("create_time"))));
        }
        return items;
    }

    /**
     * 入参在库里以 JSON 文本保存，返回给前端时还原成对象，避免前端二次解析。
     *
     * @param value 数据库值
     * @return 解析后的对象，解析失败原样返回
     */
    private static Object parseJson(Object value) {
        if (value == null) {
            return null;
        }
        String text = value.toString();
        if (text.isBlank()) {
            return null;
        }
        Object parsed = ApiJson.readOrNull(text);
        return parsed == null ? text : parsed;
    }

    private static long longValue(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    private static Long nullableLong(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    private static boolean booleanValue(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        return value instanceof Number number && number.intValue() != 0;
    }

    private static String stringValue(Object value) {
        return value == null ? null : value.toString();
    }

    private static Instant instantValue(Object value) {
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant();
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.toInstant(ZoneOffset.UTC);
        }
        return null;
    }
}
