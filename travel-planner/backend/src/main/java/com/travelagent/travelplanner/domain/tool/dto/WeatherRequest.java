package com.travelagent.travelplanner.domain.tool.dto;

import java.time.LocalDate;

/**
 * 天气查询入参，对应工具 {@code get_weather}。
 *
 * <p>《需求文档》FR-3.7 要求返回逐日预报、穿衣建议、降雨提示与恶劣天气提示，
 * 因此按城市加日期区间查询，区间最长 15 天。</p>
 *
 * @param city 城市名，必填
 * @param startDate 起始日期，必填
 * @param endDate 结束日期，必填
 */
public record WeatherRequest(String city, LocalDate startDate, LocalDate endDate) {

    /**
     * 规范化构造，区间倒置时互换，超长时截断。
     */
    public WeatherRequest {
        city = city == null ? "" : city.trim();
        if (startDate != null && endDate != null && endDate.isBefore(startDate)) {
            LocalDate swap = startDate;
            startDate = endDate;
            endDate = swap;
        }
        if (startDate != null && endDate != null && endDate.isAfter(startDate.plusDays(14))) {
            endDate = startDate.plusDays(14);
        }
    }
}
