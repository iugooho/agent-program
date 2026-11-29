package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 行程列表行。
 *
 * @param id 主键
 * @param title 标题
 * @param destinations 目的地
 * @param startDate 出发日期
 * @param totalDays 天数
 * @param totalCost 总费用
 * @param status 状态
 * @param version 版本号
 * @param shareToken 分享令牌
 * @param updateTime 更新时间
 */
public record ItinerarySummaryRow(
        long id,
        String title,
        String destinations,
        String startDate,
        int totalDays,
        BigDecimal totalCost,
        String status,
        int version,
        String shareToken,
        LocalDateTime updateTime) {
}
