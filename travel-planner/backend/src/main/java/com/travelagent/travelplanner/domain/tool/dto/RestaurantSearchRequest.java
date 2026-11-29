package com.travelagent.travelplanner.domain.tool.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 餐饮查询入参，对应工具 {@code search_restaurants}。
 *
 * <p>《需求文档》FR-3.8 要求按特色菜、餐厅、小吃街查询，支持忌口过滤（不吃辣、清真、素食）
 * 与按行程点位顺路过滤。顺路过滤需要行李点位坐标，因此接收 {@code anchorLatitude} 与
 * {@code anchorLongitude}，由工具层算直线距离后裁剪。</p>
 *
 * @param city 城市名，必填
 * @param location 位置关键词，例如"西湖""夫子庙"
 * @param keyword 特色菜或菜系关键词，可为空
 * @param taste 口味偏好，可为空
 * @param dietary 忌口标签，例如"不吃辣""清真""素食"
 * @param anchorLatitude 顺路过滤的基准点纬度，可为空
 * @param anchorLongitude 顺路过滤的基准点经度，可为空
 * @param maxDistanceMeters 距基准点最大距离，米；基准点为空时忽略
 * @param maxPricePerPerson 人均消费上限，元
 * @param limit 返回条数上限
 */
public record RestaurantSearchRequest(
        String city,
        String location,
        String keyword,
        String taste,
        List<String> dietary,
        BigDecimal anchorLatitude,
        BigDecimal anchorLongitude,
        Integer maxDistanceMeters,
        BigDecimal maxPricePerPerson,
        Integer limit) {

    /**
     * 规范化构造。
     */
    public RestaurantSearchRequest {
        city = city == null ? "" : city.trim();
        location = location == null ? "" : location.trim();
        keyword = keyword == null ? "" : keyword.trim();
        taste = taste == null ? "" : taste.trim();
        dietary = dietary == null ? List.of() : dietary.stream()
                .filter(item -> item != null && !item.isBlank())
                .map(String::trim)
                .toList();
        maxDistanceMeters = maxDistanceMeters == null || maxDistanceMeters <= 0
                ? 5000 : Math.min(maxDistanceMeters, 50000);
        limit = limit == null || limit <= 0 ? 10 : Math.min(limit, 30);
    }
}
