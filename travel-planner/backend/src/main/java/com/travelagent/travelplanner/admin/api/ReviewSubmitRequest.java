package com.travelagent.travelplanner.admin.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 提交审核记录请求。
 *
 * @param targetType 审核对象类型，如 ITINERARY / PRODUCT_LINE / CONTENT
 * @param targetId 审核对象主键
 * @param title 标题
 * @param summary 摘要
 */
public record ReviewSubmitRequest(
        @NotBlank
        @Size(max = 50)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "ITINERARY") String targetType,
        @NotBlank
        @Size(max = 64)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "1024") String targetId,
        @NotBlank
        @Size(max = 200)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "成都三日游方案") String title,
        @Size(max = 1000)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String summary) {
}
