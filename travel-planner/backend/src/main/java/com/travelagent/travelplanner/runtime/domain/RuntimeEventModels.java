package com.travelagent.travelplanner.runtime.domain;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 统一运行事件模块的领域模型：查询条件、列表/详情视图、最近运行汇总、分组行、Java 工具快照。
 *
 * <p>对应表 {@code runtime_events}（V36）。Python agent_core 事件与 Java tool_calls
 * 都规范化成这里的视图，后台运行日志一个接口查全量。</p>
 */
public final class RuntimeEventModels {

    private RuntimeEventModels() {
    }

    /**
     * 运行日志查询条件。所有条件可空，空条件表示不过滤。
     *
     * @param from 起始时间（含）
     * @param to 结束时间（含）
     * @param userId 用户 ID
     * @param tripId 行程 ID
     * @param runId run ID
     * @param agentName Agent 名
     * @param toolName 工具名
     * @param status 状态：ok/degraded/failed/timeout
     * @param eventType 事件类型：AGENT_STEP/TOOL_CALL
     * @param eventSource 来源：PYTHON_AGENT/JAVA_TOOL
     * @param reasonCode 结构化原因码
     * @param degraded 是否只看降级
     * @param keyword 关键字（原因/错误码/工具/Agent/run/trip）
     * @param page 页码，从 1 开始
     * @param size 每页条数
     */
    public record RuntimeEventQuery(
            LocalDateTime from,
            LocalDateTime to,
            Long userId,
            String tripId,
            String runId,
            String agentName,
            String toolName,
            String status,
            String eventType,
            String eventSource,
            String reasonCode,
            Boolean degraded,
            String keyword,
            int page,
            int size) {

        /** 规范化页码，最小 1。 */
        public int safePage() {
            return Math.max(1, page);
        }

        /** 规范化每页条数，限制在 1..200。 */
        public int safeSize() {
            if (size <= 0) {
                return 20;
            }
            return Math.min(200, size);
        }

        /** 偏移量。 */
        public int offset() {
            return (safePage() - 1) * safeSize();
        }
    }

    /**
     * 运行事件视图，列表与详情共用。
     *
     * <p>traceId / toolCallId / requestId / runId / tripId 五个关联标识都返回，
     * 让“指标 → 日志 → 轨迹”可以互相跳转。</p>
     */
    public record RuntimeEventView(
            Long id,
            String eventId,
            String eventSource,
            String eventType,
            String status,
            String runId,
            String tripId,
            Long userId,
            Long traceId,
            Long toolCallId,
            String requestId,
            String agentName,
            String toolName,
            Integer round,
            Long seq,
            Integer attempt,
            String reasonCode,
            String reasonText,
            String errorCode,
            String sourceName,
            String fallbackAction,
            String city,
            String adcode,
            Integer durationMs,
            String detail,
            LocalDateTime createTime) {
    }

    /**
     * 最近运行汇总（按 run_id 聚合）。
     */
    public record RuntimeRunSummary(
            String runId,
            String tripId,
            Long userId,
            LocalDateTime startTime,
            LocalDateTime lastTime,
            Long eventCount,
            Long degradedCount,
            Long failedCount) {
    }

    /**
     * 分组统计行（按工具/原因/Agent/来源/状态）。
     */
    public record RuntimeGroupRow(
            String groupKey,
            Long totalCount,
            Long degradedCount,
            Long failedCount,
            Double avgDurationMs) {
    }

    /**
     * 短时间内重复异常的运行告警行。
     *
     * @param toolName 工具名
     * @param reasonCode 原因码
     * @param abnormalCount 异常次数
     * @param degradedCount 降级次数
     * @param failedCount 失败或超时次数
     * @param lastTime 最近发生时间
     */
    public record RuntimeAlertRow(
            String toolName,
            String reasonCode,
            Long abnormalCount,
            Long degradedCount,
            Long failedCount,
            LocalDateTime lastTime) {
    }

    /**
     * Java 原生工具（tool_calls）写入统一事件表所需的快照，由 tool 模块组装，
     * runtime 模块不反向依赖 tool 模块的实体。
     */
    public record JavaToolCallSnapshot(
            Long toolCallId,
            String toolName,
            Long userId,
            String requestId,
            String status,
            int costMs,
            boolean degraded,
            String degradeReason,
            String errorMessage,
            String requestParam,
            String responseBody) {
    }

    /**
     * 分页结果。
     */
    public record RuntimeEventPage(
            List<RuntimeEventView> items,
            long total,
            int page,
            int size) {
    }
}
