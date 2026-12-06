package com.travelagent.travelplanner.itinerary.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/**
 * 旧版同步旅行规划请求。
 *
 * @param message 自然语言旅行需求
 * @deprecated 使用异步智能体生成接口
 */
@Deprecated(forRemoval = true)
public record TripPlanRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "请描述目的地、天数和旅行偏好")
        String message) {
}
