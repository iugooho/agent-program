package com.travelagent.travelplanner.itinerary.domain.plan;

import java.math.BigDecimal;

/**
 * 住宿方案快照。
 *
 * @param name 酒店名称
 * @param address 酒店地址
 * @param nightlyCost 单间每晚价格
 * @param checkInDate 入住日期
 * @param checkOutDate 退房日期
 * @param notes 备注
 */
public record HotelPlan(
        String name,
        String address,
        BigDecimal nightlyCost,
        String checkInDate,
        String checkOutDate,
        String notes) {

    /**
     * 判断住宿快照是否为空。
     *
     * @return true 表示当天无住宿安排
     */
    public boolean isEmpty() {
        return name == null || name.isBlank();
    }

    /**
     * 获取每晚价格，缺失时返回 0。
     *
     * @return 每晚价格
     */
    public BigDecimal costOrZero() {
        return nightlyCost == null ? BigDecimal.ZERO.setScale(2) : nightlyCost;
    }
}
