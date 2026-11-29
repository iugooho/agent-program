package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
/**
 * 手动编辑请求。
 */
@Schema(name = "ItineraryPatchRequest")
public record ItineraryPatchRequest(
        @Schema(description = "客户端持有的版本号", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer expectedVersion,
        @Schema(description = "编辑操作列表", requiredMode = Schema.RequiredMode.REQUIRED)
        List<PatchOperationRequest> operations,
        @Schema(description = "编辑说明", requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
        String notes) {
}
