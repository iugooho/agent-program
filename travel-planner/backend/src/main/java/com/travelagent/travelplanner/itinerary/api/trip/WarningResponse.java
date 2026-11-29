package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
/**
 * 结构化告警。
 */
@Schema(name = "WarningResponse")
public record WarningResponse(
        @Schema(description = "规则编码", requiredMode = Schema.RequiredMode.REQUIRED)
        String code,
        @Schema(description = "级别 INFO/WARN/ERROR", requiredMode = Schema.RequiredMode.REQUIRED)
        String level,
        @Schema(description = "关联天数", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer dayNo,
        @Schema(description = "说明", requiredMode = Schema.RequiredMode.REQUIRED)
        String message) {
}
