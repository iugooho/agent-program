package com.travelagent.travelplanner.domain.tool.dto;

import java.math.BigDecimal;

/**
 * 点位坐标。
 *
 * <p>矩阵计算入参里的地点只用名称加坐标描述，不依赖景点主键，便于把酒店、餐厅、
 * 车站混在同一个矩阵里一并计算。</p>
 *
 * @param key 调用方自定义的稳定标识，例如 {@code attraction:12}
 * @param name 可读名称
 * @param latitude 纬度，WGS84
 * @param longitude 经度，WGS84
 */
public record GeoPoint(
        String key,
        String name,
        BigDecimal latitude,
        BigDecimal longitude) {

    /**
     * 规范化构造。
     */
    public GeoPoint {
        key = key == null ? "" : key.trim();
        name = name == null ? "" : name.trim();
        latitude = latitude == null ? BigDecimal.ZERO : latitude;
        longitude = longitude == null ? BigDecimal.ZERO : longitude;
    }
}
