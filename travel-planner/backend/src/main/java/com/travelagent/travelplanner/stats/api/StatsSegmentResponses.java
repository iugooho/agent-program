package com.travelagent.travelplanner.stats.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 用户画像分组接口响应体。 */
public final class StatsSegmentResponses {

    private StatsSegmentResponses() {
    }

    /**
     * 画像分组总览。
     *
     * @param totalUsers 参与分组的用户总数
     * @param windowDays 统计窗口天数
     * @param segments 分组明细
     */
    @Schema(description = "用户画像分组总览")
    public record Overview(
            @Schema(description = "参与分组的用户总数", example = "128") long totalUsers,
            @Schema(description = "统计窗口天数", example = "90") int windowDays,
            @Schema(description = "分组明细，从高频到流失") List<Segment> segments) {
    }

    /**
     * 单个分组。
     *
     * @param segment 分组编码
     * @param label 分组中文名
     * @param userCount 用户数
     * @param eventCount 事件总数
     * @param avgEventCount 人均事件数
     * @param share 占比（百分比）
     */
    @Schema(description = "画像分组")
    public record Segment(
            @Schema(description = "分组编码", example = "ACTIVE") String segment,
            @Schema(description = "分组中文名", example = "活跃") String label,
            @Schema(description = "用户数") long userCount,
            @Schema(description = "事件总数") long eventCount,
            @Schema(description = "人均事件数") double avgEventCount,
            @Schema(description = "占全部用户的比例（百分比）", example = "42.5") double share) {
    }
}
