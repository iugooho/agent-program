package com.travelagent.travelplanner.itinerary.domain.plan;

import java.math.BigDecimal;

/**
 * 可排期的景点候选，来源为旅行工具层返回值。
 *
 * @param city 所在城市
 * @param name 名称
 * @param category 类别
 * @param address 地址
 * @param ticketCost 单人门票
 * @param openTime 开放时间，格式 HH:mm
 * @param closeTime 关闭时间，格式 HH:mm
 * @param recommendedMinutes 建议游玩时长
 * @param indoor 是否室内景点，用于天气降级
 */
public record AttractionCandidate(
        String city,
        String name,
        String category,
        String address,
        BigDecimal ticketCost,
        String openTime,
        String closeTime,
        int recommendedMinutes,
        boolean indoor) {

    /**
     * 获取单人门票，缺失时返回 0。
     *
     * @return 门票费用
     */
    public BigDecimal costOrZero() {
        return ticketCost == null ? BigDecimal.ZERO.setScale(2) : ticketCost;
    }
}
