package com.travelagent.travelplanner.tool.api.dto;

import java.util.List;

/**
 * 行程数据来源响应：某个旅行计划引用了哪些实时数据、什么时候取的。
 *
 * @param tripId 旅行计划主键
 * @param items  证据列表
 * @param total  证据条数
 */
public record TripSourceResponse(long tripId, List<EvidenceItemResponse> items, int total) {
}
