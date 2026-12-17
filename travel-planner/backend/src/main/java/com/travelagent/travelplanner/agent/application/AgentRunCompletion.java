package com.travelagent.travelplanner.agent.application;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 智能体 run 收尾时回调上来的载荷。
 *
 * <p>字段名与 agent-service 的 {@code CompleteRunRequest} 一致（snake_case 由 Jackson 映射）。
 * {@code itinerary} 用 {@link JsonNode} 透传：行程结构由智能体定义、由 E 落库，
 * Java 这边不做类型化，避免每次改字段都要动两处。</p>
 *
 * @param runId run 标识
 * @param tripId 行程标识；agent 侧不一定回传，缺省时由落库方按 run 反查会话
 * @param status 终态：completed / failed / cancelled / timeout
 * @param itinerary 成稿行程，失败时为 null
 * @param error 失败原因
 * @param errorCode 失败业务码
 */
public record AgentRunCompletion(
        String runId,
        String tripId,
        String status,
        JsonNode itinerary,
        String error,
        Integer errorCode) {
}
