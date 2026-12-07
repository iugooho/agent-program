package com.travelagent.travelplanner.stats.api;

import java.util.List;

/** 统计大屏接口响应体。 */
public final class StatsResponses {

    private StatsResponses() {
    }

    /**
     * 大屏总览。
     *
     * @param statDate 统计日期
     * @param uv 活跃用户数
     * @param newUserCnt 新增用户数
     * @param conversationCnt 会话数
     * @param tripCnt 行程数
     * @param exportCnt 导出数
     * @param conversionRate 转化率
     * @param avgGenerateMs 规划平均耗时
     * @param toolSuccessRate 工具成功率
     * @param degradedCnt 降级次数
     * @param topCities 热门目的地
     */
    public record Overview(
            String statDate,
            int uv,
            int newUserCnt,
            int conversationCnt,
            int tripCnt,
            int exportCnt,
            double conversionRate,
            int avgGenerateMs,
            double toolSuccessRate,
            int degradedCnt,
            List<RankItem> topCities) {
    }

    /**
     * 趋势点。
     *
     * @param statDate 统计日期
     * @param uv 活跃用户数
     * @param conversationCnt 会话数
     * @param tripCnt 行程数
     * @param exportCnt 导出数
     * @param conversionRate 转化率
     */
    public record TrendPoint(
            String statDate,
            int uv,
            int conversationCnt,
            int tripCnt,
            int exportCnt,
            double conversionRate) {
    }

    /**
     * 趋势响应。
     *
     * @param days 天数
     * @param points 趋势点
     */
    public record Trend(int days, List<TrendPoint> points) {
    }

    /**
     * 榜单项。
     *
     * @param name 维度取值
     * @param value 计数
     */
    public record RankItem(String name, int value) {
    }

    /**
     * 环节耗时项。
     *
     * @param step 环节名称
     * @param count 执行次数
     * @param avgMs 平均耗时
     */
    public record StepPerf(String step, int count, int avgMs) {
    }

    /**
     * 聚合结果。
     *
     * @param statDate 统计日期
     * @param tripCnt 行程数
     * @param conversationCnt 会话数
     */
    public record Aggregate(String statDate, int tripCnt, int conversationCnt) {
    }
}
