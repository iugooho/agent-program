package com.travelagent.travelplanner.domain.tool.dto;

import java.time.LocalDate;

/**
 * 大交通查询入参，对应工具 {@code search_transport}。
 *
 * <p>《需求文档》FR-3.3 要求支持飞机、高铁、火车三类，并支持"时间优先 / 价格优先"两种排序。
 * 排序在此只作为开关透传，最终选哪个方案由行程引擎决定。</p>
 *
 * @param fromCity 出发城市名
 * @param toCity 到达城市名
 * @param date 出发日期，必填
 * @param transportType 交通类型，取值 AIR / RAIL / TRAIN；为空表示全部
 * @param sortBy 排序方式，取值 TIME_FIRST / PRICE_FIRST；默认 PRICE_FIRST
 * @param maxResults 返回条数上限
 */
public record TransportSearchRequest(
        String fromCity,
        String toCity,
        LocalDate date,
        String transportType,
        String sortBy,
        Integer maxResults) {

    /** 排序：时间优先。 */
    public static final String SORT_TIME_FIRST = "TIME_FIRST";

    /** 排序：价格优先。 */
    public static final String SORT_PRICE_FIRST = "PRICE_FIRST";

    /**
     * 规范化构造。
     */
    public TransportSearchRequest {
        fromCity = fromCity == null ? "" : fromCity.trim();
        toCity = toCity == null ? "" : toCity.trim();
        transportType = transportType == null ? "" : transportType.trim().toUpperCase();
        sortBy = sortBy == null || sortBy.isBlank() ? SORT_PRICE_FIRST : sortBy.trim().toUpperCase();
        maxResults = maxResults == null || maxResults <= 0 ? 10 : Math.min(maxResults, 30);
    }
}
