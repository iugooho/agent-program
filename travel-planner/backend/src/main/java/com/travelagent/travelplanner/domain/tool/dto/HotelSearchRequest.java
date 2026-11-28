package com.travelagent.travelplanner.domain.tool.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 住宿查询入参，对应工具 {@code search_hotels}。
 *
 * <p>《需求文档》FR-3.6 要求支持"近景区、近地铁、亲子、含早餐、停车"等条件，返回名称、位置、
 * 价格、评分、设施。这些条件统一放在 {@code facilities} 里做交集匹配。</p>
 *
 * @param city 城市名，必填
 * @param location 位置偏好，例如"西湖景区"或"地铁 2 号线"，可为空
 * @param checkIn 入住日期
 * @param nights 入住晚数
 * @param maxPricePerNight 每晚预算上限，元；为空表示不限
 * @param facilities 必需设施标签，例如"含早餐""停车""亲子"
 * @param limit 返回条数上限
 */
public record HotelSearchRequest(
        String city,
        String location,
        LocalDate checkIn,
        Integer nights,
        BigDecimal maxPricePerNight,
        List<String> facilities,
        Integer limit) {

    /**
     * 规范化构造。
     */
    public HotelSearchRequest {
        city = city == null ? "" : city.trim();
        location = location == null ? "" : location.trim();
        nights = nights == null || nights <= 0 ? 1 : Math.min(nights, 30);
        facilities = facilities == null ? List.of() : facilities.stream()
                .filter(item -> item != null && !item.isBlank())
                .map(String::trim)
                .toList();
        limit = limit == null || limit <= 0 ? 10 : Math.min(limit, 30);
    }
}
