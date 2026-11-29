package com.travelagent.travelplanner.itinerary.domain.plan;

import java.math.BigDecimal;
import java.util.List;

/**
 * 排期所需的需求输入，由对话通道或前端表单提供。
 *
 * @param title 行程标题
 * @param departureCity 出发城市
 * @param destinations 目的地城市，按访问顺序
 * @param startDate 出发日期
 * @param days 出行天数
 * @param travelers 出行人数
 * @param budget 预算上限，未填写时为 null
 * @param intensity 强度偏好
 * @param forbiddenItems 用户禁忌，例如“不要购物”
 * @param preferences 其他偏好描述
 */
public record ItineraryRequirement(
        String title,
        String departureCity,
        List<String> destinations,
        String startDate,
        int days,
        int travelers,
        BigDecimal budget,
        IntensityLevel intensity,
        List<String> forbiddenItems,
        List<String> preferences) {

    /**
     * 紧凑构造，保证集合字段非空。
     */
    public ItineraryRequirement {
        destinations = destinations == null ? List.of() : List.copyOf(destinations);
        forbiddenItems = forbiddenItems == null ? List.of() : List.copyOf(forbiddenItems);
        preferences = preferences == null ? List.of() : List.copyOf(preferences);
        intensity = intensity == null ? IntensityLevel.BALANCED : intensity;
        days = Math.max(days, 1);
        travelers = Math.max(travelers, 1);
    }
}
