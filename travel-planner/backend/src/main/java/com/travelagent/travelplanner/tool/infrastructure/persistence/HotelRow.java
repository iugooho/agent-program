package com.travelagent.travelplanner.tool.infrastructure.persistence;

import java.math.BigDecimal;

/**
 * 住宿表行对象。
 *
 * @param id 主键
 * @param name 酒店名称
 * @param city 城市
 * @param location 位置描述文字
 * @param pricePerNight 每晚价格
 * @param score 评分
 * @param tags 设施标签 JSON 原文
 * @param latitude 纬度
 * @param longitude 经度
 * @param recommendReason 数据源给出的推荐说明
 * @param bookingUrl 预订链接
 * @param sourceId 数据源侧标识
 * @param sourceName 数据源名称
 */
public record HotelRow(
        Long id,
        String name,
        String city,
        String location,
        BigDecimal pricePerNight,
        BigDecimal score,
        String tags,
        BigDecimal latitude,
        BigDecimal longitude,
        String recommendReason,
        String bookingUrl,
        String sourceId,
        String sourceName) {
}
