package com.travelagent.travelplanner.stats.domain;

/**
 * 埋点投递统计。
 *
 * <p>放在独立类型里而不是塞进 StatsModels，是因为它只服务于「队列健康度」这一个展示点，
 * 和榜单、趋势那种统计口径没有关系。</p>
 *
 * @param enabled 是否走消息队列
 * @param published 进队列的消息数
 * @param fallbackToDb 本地兜底落库条数
 * @param failed 投递失败次数
 * @param breakerOpen 是否在熔断窗口内
 */
public record StatsMqMetrics(
        boolean enabled,
        long published,
        long fallbackToDb,
        long failed,
        boolean breakerOpen) {
}
