package com.travelagent.travelplanner.knowledge.api;

import java.util.List;

/**
 * 智能体上报"这次跑了哪些节点/边"，前端拿来点亮。
 *
 * @param runId 一次规划的 run id
 * @param agent 哪个环节命中的：research / planner / critic
 * @param nodeKeys 命中的节点键
 * @param edgeKeys 命中的边键
 */
public record KgHitReport(
        String runId,
        String agent,
        List<String> nodeKeys,
        List<String> edgeKeys) {
}
