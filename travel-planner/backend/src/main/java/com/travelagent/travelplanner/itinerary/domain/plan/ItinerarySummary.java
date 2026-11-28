package com.travelagent.travelplanner.itinerary.domain.plan;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 行程列表行。
 *
 * @param id 行程主键
 * @param title 标题
 * @param destinations 目的地城市
 * @param startDate 出发日期
 * @param totalDays 天数
 * @param totalCost 合计费用
 * @param status 状态
 * @param version 当前版本号
 * @param shareToken 分享令牌
 * @param updateTime 更新时间
 */
public record ItinerarySummary(
        long id,
        String title,
        List<String> destinations,
        String startDate,
        int totalDays,
        BigDecimal totalCost,
        ItineraryStatus status,
        int version,
        String shareToken,
        LocalDateTime updateTime) {

    /**
     * 紧凑构造，保证集合字段非空。
     */
    public ItinerarySummary {
        destinations = destinations == null ? List.of() : List.copyOf(destinations);
    }
}
