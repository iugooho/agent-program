package com.travelagent.travelplanner.knowledge.api;

/**
 * 图谱边（画布上的一条线）。
 *
 * @param edgeKey 业务键
 * @param sourceKey 起点节点键
 * @param targetKey 终点节点键
 * @param relation NEAR / ROUTE / CONTAINS / RELATED
 * @param weight 语义权重（GraphRAG 的共现强度）
 * @param km 直线距离，可为空
 * @param description 关系说明
 * @param source 数据来源
 */
public record KgEdgeView(
        String edgeKey,
        String sourceKey,
        String targetKey,
        String relation,
        Double weight,
        Double km,
        String description,
        String source) {
}
