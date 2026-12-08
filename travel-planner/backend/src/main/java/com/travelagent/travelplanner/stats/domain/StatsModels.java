package com.travelagent.travelplanner.stats.domain;

import java.time.LocalDate;

/** 统计域模型：聚合结果、榜单行与埋点事件，全部是不依赖框架的纯数据。 */
public final class StatsModels {

    /** 会话创建事件（一次有效的规划会话开启）。 */
    public static final String EVENT_CONVERSATION_CREATED = "CONVERSATION_CREATED";
    /** 登录成功事件，用户维度；活跃用户（UV）按它去重统计。 */
    public static final String EVENT_LOGIN = "LOGIN";
    /** 行程生成成功事件，带耗时。 */
    public static final String EVENT_TRIP_GENERATED = "TRIP_GENERATED";
    /** 导出完成事件，维度是导出格式。 */
    public static final String EVENT_EXPORT_COMPLETED = "EXPORT_COMPLETED";
    /** 外部工具调用事件，带成功与降级标记。 */
    public static final String EVENT_TOOL_CALLED = "TOOL_CALLED";
    /** 智能体单步执行事件，维度是环节名称。 */
    public static final String EVENT_AGENT_STEP = "AGENT_STEP";
    /** 智能体降级事件，避免把智能体降级混进工具调用成功率。 */
    public static final String EVENT_DEGRADED = "DEGRADED";
    /** 目的地维度。 */
    public static final String DIM_CITY = "CITY";
    /** 导出格式维度。 */
    public static final String DIM_EXPORT_TYPE = "EXPORT_TYPE";
    /** 智能体环节维度。 */
    public static final String DIM_STEP = "STEP";

    private StatsModels() {
    }

    /**
     * 按天汇总行。
     *
     * @param statDate 统计日期
     * @param uv 当日活跃用户数
     * @param newUserCnt 当日新增用户数
     * @param conversationCnt 当日新建会话数
     * @param tripCnt 当日生成行程数
     * @param exportCnt 当日导出完成数
     * @param generateCnt 当日规划触发次数
     * @param avgGenerateMs 规划平均耗时（毫秒）
     * @param toolSuccessRate 工具调用成功率（百分比）
     * @param degradedCnt 降级返回次数
     * @param conversionRate 会话转化率（百分比）
     */
    public record Daily(
            LocalDate statDate,
            int uv,
            int newUserCnt,
            int conversationCnt,
            int tripCnt,
            int exportCnt,
            int generateCnt,
            int avgGenerateMs,
            double toolSuccessRate,
            int degradedCnt,
            double conversionRate) {
    }

    /**
     * 趋势点。
     *
     * @param statDate 统计日期
     * @param uv 当日活跃用户数
     * @param conversationCnt 当日新建会话数
     * @param tripCnt 当日生成行程数
     * @param exportCnt 当日导出完成数
     * @param conversionRate 会话转化率
     */
    public record TrendPoint(
            LocalDate statDate,
            int uv,
            int conversationCnt,
            int tripCnt,
            int exportCnt,
            double conversionRate) {
    }

    /**
     * 榜单行。
     *
     * @param dimKey 维度取值
     * @param cnt 计数
     */
    public record RankItem(String dimKey, int cnt) {
    }

    /**
     * 智能体环节耗时行。
     *
     * @param stepName 环节名称
     * @param totalCnt 执行次数
     * @param avgMs 平均耗时（毫秒，保留一位小数：环节普遍在亚毫秒级，整数表达不了）
     */
    public record StepPerf(String stepName, int totalCnt, double avgMs) {
    }

    /**
     * 按事件类型汇总的一行：一条分组 SQL 就能同时拿到次数、成功数、降级数和平均耗时。
     *
     * @param eventType 事件类型
     * @param totalCnt 事件总数
     * @param successCnt 成功事件数
     * @param degradedCnt 降级事件数
     * @param avgMs 平均耗时（毫秒），该类事件没有耗时字段时为空
     */
    public record EventSummary(String eventType, int totalCnt, int successCnt, int degradedCnt, Integer avgMs) {
    }

    /**
     * 当日用户汇总。
     *
     * @param newUserCnt 新增用户数
     * @param activeUserCnt 活跃用户数
     */
    public record UserSummary(int newUserCnt, int activeUserCnt) {
    }

    /**
     * 埋点事件。
     *
     * @param eventId 事件唯一标识，用于去重
     * @param eventType 事件类型
     * @param userId 用户主键，未登录时为空
     * @param durationMs 耗时毫秒，可为空
     * @param success 是否成功
     * @param degraded 是否降级
     * @param dimKey 维度取值，可为空
     * @param reasonCode 结构化原因码，例如 AMAP_TIMEOUT / EMPTY_RESULT
     * @param reasonText 原因文本（已截断，不含密钥与完整 Prompt）
     * @param errorCode 外部数据源错误码
     * @param source 数据来源，例如 amap
     * @param fallbackAction 降级后的兜底动作
     * @param runId run 标识
     * @param tripId 行程标识
     * @param requestId HTTP 请求 ID
     * @param attempt 第几次尝试
     */
    public record Event(
            String eventId,
            String eventType,
            Long userId,
            Integer durationMs,
            boolean success,
            boolean degraded,
            String dimKey,
            String reasonCode,
            String reasonText,
            String errorCode,
            String source,
            String fallbackAction,
            String runId,
            String tripId,
            String requestId,
            Integer attempt) {

        /**
         * 兼容旧调用的 7 参构造：结构化原因字段全部为空。
         *
         * @param eventId 事件唯一标识
         * @param eventType 事件类型
         * @param userId 用户主键
         * @param durationMs 耗时毫秒
         * @param success 是否成功
         * @param degraded 是否降级
         * @param dimKey 维度取值
         */
        public Event(String eventId, String eventType, Long userId, Integer durationMs,
                     boolean success, boolean degraded, String dimKey) {
            this(eventId, eventType, userId, durationMs, success, degraded, dimKey,
                    null, null, null, null, null, null, null, null, null);
        }

        /**
         * 构造一个成功事件，事件 ID 自动生成。
         *
         * <p>走队列时消息可能重投、也可能投递超时后被本地兜底再写一次，
         * 事件 ID 就是让数据库那一层能把重复的那条认出来。</p>
         *
         * @param eventType 事件类型
         * @param userId 用户主键
         * @param durationMs 耗时毫秒
         * @param dimKey 维度取值
         * @return 事件
         */
        public static Event success(String eventType, Long userId, Integer durationMs, String dimKey) {
            return new Event(newEventId(), eventType, userId, durationMs, true, false, dimKey);
        }

        /**
         * 生成事件唯一标识。
         *
         * @return 32 位无横线 UUID
         */
        public static String newEventId() {
            return java.util.UUID.randomUUID().toString().replace("-", "");
        }
    }

    /**
     * 降级/失败的结构化原因上下文，随埋点事件一起落库。
     *
     * @param reasonCode 原因码
     * @param reasonText 原因文本
     * @param errorCode 外部错误码
     * @param source 数据来源
     * @param fallbackAction 兜底动作
     * @param runId run 标识
     * @param tripId 行程标识
     * @param requestId 请求 ID
     * @param attempt 尝试次数
     */
    public record DegradeReason(
            String reasonCode,
            String reasonText,
            String errorCode,
            String source,
            String fallbackAction,
            String runId,
            String tripId,
            String requestId,
            Integer attempt) {

        /** 空原因，用于旧调用方。 */
        public static DegradeReason empty() {
            return new DegradeReason(null, null, null, null, null, null, null, null, null);
        }
    }
}
