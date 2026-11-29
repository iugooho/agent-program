package com.travelagent.travelplanner.agent.application.tool;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 一次内部工具调用的上下文。
 *
 * <p>{@code runId} 与 {@code tripId} 必须原样带进 {@code tool_calls} 溯源表：
 * 出了问题要能从行程倒查到"哪个 run 的哪一步调了哪个工具、耗时多少"。</p>
 *
 * @param runId run 标识
 * @param tripId 行程 ID
 * @param args 工具参数，结构由各工具自己约定
 */
public record ToolInvocation(String runId, String tripId, JsonNode args) {
}
