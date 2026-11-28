package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import java.math.BigDecimal;

/**
 * 行程明细行。
 *
 * @param id 主键
 * @param itineraryId 行程主键
 * @param itineraryDayId 日期主键
 * @param version 版本号
 * @param dayNo 第几天
 * @param seqNo 日内顺序
 * @param itemType 类型
 * @param title 标题
 * @param startTime 开始时间
 * @param endTime 结束时间
 * @param location 地点
 * @param cost 费用
 * @param fixed 是否固定
 * @param notes 备注
 */
public record ItineraryItemRow(
        long id,
        long itineraryId,
        Long itineraryDayId,
        int version,
        int dayNo,
        int seqNo,
        String itemType,
        String title,
        String startTime,
        String endTime,
        String location,
        BigDecimal cost,
        boolean fixed,
        String notes) {
}
