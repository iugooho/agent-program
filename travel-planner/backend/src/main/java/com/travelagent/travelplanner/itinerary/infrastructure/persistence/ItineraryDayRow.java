package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import java.math.BigDecimal;

/**
 * 行程日期行。
 *
 * @param id 主键
 * @param itineraryId 行程主键
 * @param version 版本号
 * @param dayNo 第几天
 * @param tripDate 日期
 * @param city 城市
 * @param hotelName 酒店名
 * @param hotelAddress 酒店地址
 * @param hotelNightlyCost 每晚费用
 * @param dayTips 当日提示
 * @param intensity 强度
 */
public record ItineraryDayRow(
        long id,
        long itineraryId,
        int version,
        int dayNo,
        String tripDate,
        String city,
        String hotelName,
        String hotelAddress,
        BigDecimal hotelNightlyCost,
        String dayTips,
        String intensity) {
}
