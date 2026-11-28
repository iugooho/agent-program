package com.travelagent.travelplanner.itinerary.domain.plan;

import java.math.BigDecimal;

/**
 * 交通方案。
 *
 * @param mode 交通方式
 * @param fromCity 出发城市
 * @param toCity 到达城市
 * @param departTime 出发时间
 * @param arriveTime 到达时间
 * @param durationMinutes 耗时分钟数
 * @param cost 单人费用
 * @param notes 备注
 */
public record TransportPlan(
        String mode,
        String fromCity,
        String toCity,
        String departTime,
        String arriveTime,
        int durationMinutes,
        BigDecimal cost,
        String notes) {

    /**
     * 获取单人费用，缺失时返回 0。
     *
     * @return 单人费用
     */
    public BigDecimal costOrZero() {
        return cost == null ? BigDecimal.ZERO.setScale(2) : cost;
    }

    /**
     * 判断交通方案是否为空。
     *
     * @return true 表示当天无城际交通
     */
    public boolean isEmpty() {
        return mode == null || mode.isBlank();
    }
}
