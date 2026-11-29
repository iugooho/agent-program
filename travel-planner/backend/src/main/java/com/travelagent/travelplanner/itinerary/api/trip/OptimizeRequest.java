package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
/**
 * 增量重算请求。
 */
@Schema(name = "OptimizeRequest")
public record OptimizeRequest(
        @Schema(description = "客户端持有的版本号", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer expectedVersion,
        @Schema(description = "可选编辑操作，为空时按天修复时间轴", requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
        List<PatchOperationRequest> operations) {
}
