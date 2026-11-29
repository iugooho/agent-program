package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
/**
 * 行程列表项。
 */
@Schema(name = "ItinerarySummaryResponse")
public record ItinerarySummaryResponse(
        @Schema(description = "行程主键", requiredMode = Schema.RequiredMode.REQUIRED)
        Long id,
        @Schema(description = "标题", requiredMode = Schema.RequiredMode.REQUIRED)
        String title,
        @Schema(description = "目的地", requiredMode = Schema.RequiredMode.REQUIRED)
        List<String> destinations,
        @Schema(description = "出发日期", requiredMode = Schema.RequiredMode.REQUIRED)
        String startDate,
        @Schema(description = "总天数", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer totalDays,
        @Schema(description = "总费用", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal totalCost,
        @Schema(description = "状态", requiredMode = Schema.RequiredMode.REQUIRED)
        String status,
        @Schema(description = "版本号", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer version,
        @Schema(description = "分享令牌", requiredMode = Schema.RequiredMode.REQUIRED)
        String shareToken,
        @Schema(description = "更新时间", requiredMode = Schema.RequiredMode.REQUIRED)
        String updateTime) {
}
