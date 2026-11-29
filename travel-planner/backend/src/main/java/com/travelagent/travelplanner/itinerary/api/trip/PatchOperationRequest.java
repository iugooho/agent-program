package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;
/**
 * 单条编辑操作。
 */
@Schema(name = "PatchOperationRequest")
public record PatchOperationRequest(
        @Schema(description = "操作类型：ADD_ATTRACTION/REMOVE_ATTRACTION/REPLACE_HOTEL/"
                + "CHANGE_DAYS/CHANGE_BUDGET/REORDER_ITEMS", requiredMode = Schema.RequiredMode.REQUIRED)
        String operation,
        @Schema(description = "作用天数", requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
        Integer dayNo,
        @Schema(description = "目标明细主键", requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
        Long itemId,
        @Schema(description = "目标景点或酒店名称", requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
        String target,
        @Schema(description = "目标位置，用于重排", requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
        Integer targetPosition,
        @Schema(description = "附加参数，例如天数或预算金额", requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
        Map<String, Object> payload) {
}
