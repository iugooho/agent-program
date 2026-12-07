package com.travelagent.travelplanner.stats.infrastructure.persistence;

import java.time.LocalDate;

/** 统计 Mapper 查询行，列名与 record 组件名一一对应。 */
public final class StatsRows {

    private StatsRows() {
    }

    /**
     * 汇总行。
     *
     * @param statDate 统计日期
     * @param uv 活跃用户数
     * @param newUserCnt 新增用户数
     * @param conversationCnt 会话数
     * @param tripCnt 行程数
     * @param exportCnt 导出数
     * @param generateCnt 规划次数
     * @param avgGenerateMs 规划平均耗时
     * @param toolSuccessRate 工具成功率
     * @param degradedCnt 降级次数
     * @param conversionRate 转化率
     */
    public record DailyRow(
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
     * 趋势行。
     *
     * @param statDate 统计日期
     * @param uv 活跃用户数
     * @param conversationCnt 会话数
     * @param tripCnt 行程数
     * @param exportCnt 导出数
     * @param conversionRate 转化率
     */
    public record TrendRow(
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
    public record RankRow(String dimKey, int cnt) {
    }

    /**
     * 环节耗时行。
     *
     * @param dimKey 环节名称
     * @param cnt 执行次数
     * @param avgMs 平均耗时
     */
    public record StepRow(String dimKey, int cnt, Double avgMs) {
    }

    /**
     * 按事件类型汇总的查询行。
     *
     * @param eventType 事件类型
     * @param totalCnt 事件总数
     * @param successCnt 成功事件数
     * @param degradedCnt 降级事件数
     * @param avgMs 平均耗时，可为空
     */
    public record EventSummaryRow(
            String eventType,
            long totalCnt,
            long successCnt,
            long degradedCnt,
            Double avgMs) {
    }

    /**
     * 用户汇总的查询行。
     *
     * @param newUserCnt 新增用户数
     * @param activeUserCnt 活跃用户数
     */
    public record UserSummaryRow(long newUserCnt, long activeUserCnt) {
    }
}
