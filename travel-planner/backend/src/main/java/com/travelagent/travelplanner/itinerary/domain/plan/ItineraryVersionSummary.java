package com.travelagent.travelplanner.itinerary.domain.plan;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 历史版本摘要。
 *
 * @param version 版本号
 * @param status 版本状态
 * @param current 是否当前版本
 * @param totalCost 合计费用
 * @param title 标题
 * @param editor 编辑来源
 * @param createTime 创建时间
 */
public record ItineraryVersionSummary(
        int version,
        ItineraryStatus status,
        boolean current,
        BigDecimal totalCost,
        String title,
        String editor,
        LocalDateTime createTime) {
}
