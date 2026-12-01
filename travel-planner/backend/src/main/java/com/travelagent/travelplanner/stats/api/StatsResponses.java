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
     * @param onlineUsers 当前在线人数（最近 5 分钟有请求的用户，退出登录后会掉下去）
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
            List<RankItem> topCities,
            int onlineUsers) {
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
     * @param avgMs 平均耗时（毫秒，一位小数：环节在亚毫秒级，整数会让图表全是 0）
     */
    public record StepPerf(String step, int count, double avgMs) {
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

    /**
     * 埋点队列状态。
     *
     * @param enabled 是否走消息队列
     * @param queue 主队列名
     * @param deadLetterQueue 死信队列名
     * @param ready 队列里还没被消费的消息数
     * @param consumers 在线消费者数量
     * @param deadLetterCount 死信队列里堆积的消息数
     * @param published 本次启动后投进队列的消息数
     * @param fallbackToDb 本次启动后直接落库的条数
     * @param failed 本次启动后投递失败次数
     * @param consumed 本次启动后消费端已落库的条数
     * @param dropped 本次启动后因格式错误被丢弃的条数
     * @param breakerOpen 是否处于熔断窗口
     * @param connected broker 是否连得上
     */
    public record MqStatus(
            boolean enabled,
            String queue,
            String deadLetterQueue,
            long ready,
            int consumers,
            long deadLetterCount,
            long published,
            long fallbackToDb,
            long failed,
            long consumed,
            long dropped,
            boolean breakerOpen,
            boolean connected) {
    }

    /**
     * 死信重放结果。
     *
     * @param replayed 本次搬回主队列的条数
     * @param remaining 重放后死信队列里还剩多少条
     * @param enabled 队列是否开启（没开启时这个接口什么也不做）
     */
    public record Replay(int replayed, long remaining, boolean enabled) {
    }
}
