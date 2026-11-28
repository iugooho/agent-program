package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
/**
 * 历史版本摘要。
 */
@Schema(name = "ItineraryVersionResponse")
public record ItineraryVersionResponse(
        @Schema(description = "版本号", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer version,
        @Schema(description = "状态", requiredMode = Schema.RequiredMode.REQUIRED)
        String status,
        @Schema(description = "是否为当前版本", requiredMode = Schema.RequiredMode.REQUIRED)
        Boolean current,
        @Schema(description = "总费用", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal totalCost,
        @Schema(description = "标题", requiredMode = Schema.RequiredMode.REQUIRED)
        String title,
        @Schema(description = "编辑者", requiredMode = Schema.RequiredMode.REQUIRED)
        String editor,
        @Schema(description = "创建时间", requiredMode = Schema.RequiredMode.REQUIRED)
        String createTime) {
}
