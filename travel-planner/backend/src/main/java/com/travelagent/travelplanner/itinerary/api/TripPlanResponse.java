package com.travelagent.travelplanner.itinerary.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 旅行计划导出请求中的行程数据。
 *
 * @param request 旅行需求
 * @param itinerary 行程方案
 * @param mode 生成模式
 * @param savedPlanId 保存后的计划主键
 */
public record TripPlanResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) TripRequestResponse request,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItineraryResponse itinerary,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "deepseek+java") String mode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long savedPlanId) {
}
