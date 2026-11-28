package com.travelagent.travelplanner.itinerary.domain.plan;

/**
 * 行程引用的工具证据，用于导出时标注数据来源。
 *
 * @param source 数据来源标识
 * @param description 证据描述
 * @param fetchedAt 采集时间
 */
public record ToolEvidenceRef(String source, String description, String fetchedAt) {
}
