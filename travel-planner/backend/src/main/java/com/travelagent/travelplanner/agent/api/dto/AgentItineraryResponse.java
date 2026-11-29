package com.travelagent.travelplanner.agent.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 行程成稿查询的响应：状态 + 完整 itinerary。
 *
 * <p>为什么 itinerary 用 {@link JsonNode} 而不是建一个 Java 实体：行程结构由智能体侧定义
 * （天数、分段、费用拆分、降级列表），Java 只负责搬运。在这里再建一套 DTO，
 * 等于给同一个结构维护两份定义，加字段时必然有一边漏掉。</p>
 *
 * @param runId run 标识
 * @param status run 状态：running / completed / failed / cancelled / timeout / clarify
 * @param itinerary 成稿；未完成或失败时为 null
 * @param error 失败原因
 * @param errorCode 失败业务码，0 表示无错误
 */
public record AgentItineraryResponse(
        @JsonProperty("runId") String runId,
        @JsonProperty("status") String status,
        @JsonProperty("itinerary") JsonNode itinerary,
        @JsonProperty("error") String error,
        @JsonProperty("errorCode") int errorCode) {
}
