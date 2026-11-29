package com.travelagent.travelplanner.chat.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 发起规划后的返回：tripId、会话与第一帧进度。
 *
 * @param tripId 请求主键，后续 /trips/{tripId}/messages 与 /stream 都用它
 * @param conversationId 自动创建的会话
 * @param title 会话标题
 * @param progress 当前进度快照
 */
@Schema(description = "规划请求已受理")
public record TripCreatedResponse(
        long tripId,
        long conversationId,
        String title,
        PlanningProgressResponse progress) {
}
