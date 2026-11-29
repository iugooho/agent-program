package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 行程主表行。
 *
 * @param id 主键
 * @param tripRequestId 需求主键
 * @param ownerId 所有者
 * @param departmentId 部门
 * @param version 版本号
 * @param status 状态
 * @param isCurrent 是否当前版本
 * @param totalCost 总费用
 * @param title 标题
 * @param destinations 目的地
 * @param startDate 出发日期
 * @param totalDays 天数
 * @param itineraryJson 行程快照 JSON
 * @param shareToken 分享令牌
 * @param createTime 创建时间
 * @param updateTime 更新时间
 */
public record ItineraryRow(
        long id,
        long tripRequestId,
        long ownerId,
        Long departmentId,
        int version,
        String status,
        boolean isCurrent,
        BigDecimal totalCost,
        String title,
        String destinations,
        String startDate,
        int totalDays,
        String itineraryJson,
        String shareToken,
        LocalDateTime createTime,
        LocalDateTime updateTime) {
}
