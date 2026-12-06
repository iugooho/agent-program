package com.travelagent.travelplanner.knowledge.api;

import java.util.List;
import java.util.Map;

/**
 * 一次图查询的结果。节点与边分开给，前端自己布局。
 *
 * @param nodes 节点
 * @param edges 边
 * @param totalNodes 库内节点总数（受 limit 截断前）
 * @param totalEdges 库内边总数
 * @param types 各类型节点数，用于图例与筛选
 */
public record KgGraphPayload(
        List<KgNodeView> nodes,
        List<KgEdgeView> edges,
        long totalNodes,
        long totalEdges,
        Map<String, Long> types) {
}
