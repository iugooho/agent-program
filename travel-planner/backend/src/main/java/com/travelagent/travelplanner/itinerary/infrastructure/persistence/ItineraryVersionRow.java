package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 行程版本行。
 *
 * @param version 版本号
 * @param status 状态
 * @param isCurrent 是否当前版本
 * @param totalCost 总费用
 * @param title 标题
 * @param editor 编辑人
 * @param createTime 创建时间
 */
public record ItineraryVersionRow(
        int version,
        String status,
        boolean isCurrent,
        BigDecimal totalCost,
        String title,
        String editor,
        LocalDateTime createTime) {
}
