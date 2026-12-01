package com.travelagent.travelplanner.stats.domain;

import java.util.List;

/** 用户画像分组的数据结构。 */
public final class StatsSegmentModels {

    private StatsSegmentModels() {
    }

    /**
     * 单个分组的原始统计行。
     *
     * @param segment 分组编码
     * @param userCount 用户数
     * @param eventCount 事件总数
     * @param avgEventCount 人均事件数
     */
    public record SegmentRow(String segment, long userCount, long eventCount, double avgEventCount) {
    }

    /**
     * 单个分组的对外口径。
     *
     * @param segment 分组编码
     * @param label 中文名
     * @param userCount 用户数
     * @param eventCount 事件总数
     * @param avgEventCount 人均事件数
     * @param share 占全部用户的比例（百分比，保留一位小数）
     */
    public record SegmentSummary(
            String segment,
            String label,
            long userCount,
            long eventCount,
            double avgEventCount,
            double share) {
    }

    /**
     * 画像分组总览。
     *
     * @param totalUsers 参与分组的用户总数
     * @param windowDays 统计窗口天数
     * @param segments 分组明细，按从高频到流失排序
     */
    public record SegmentView(long totalUsers, int windowDays, List<SegmentSummary> segments) {
    }
}
