package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
/**
 * 工具证据引用。
 */
@Schema(name = "TripEvidenceRefResponse")
public record EvidenceRefResponse(
        @Schema(description = "来源", requiredMode = Schema.RequiredMode.REQUIRED)
        String source,
        @Schema(description = "说明", requiredMode = Schema.RequiredMode.REQUIRED)
        String description,
        @Schema(description = "采集时间", requiredMode = Schema.RequiredMode.REQUIRED)
        String fetchedAt) {
}
