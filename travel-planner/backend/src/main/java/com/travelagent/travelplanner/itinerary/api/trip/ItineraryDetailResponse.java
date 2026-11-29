package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
/**
 * 行程详情：按天排期、住宿、交通、餐饮、预算与告警。
 */
@Schema(name = "ItineraryDetailResponse")
public record ItineraryDetailResponse(
        @Schema(description = "行程主键", requiredMode = Schema.RequiredMode.REQUIRED)
        Long id,
        @Schema(description = "版本号", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer version,
        @Schema(description = "状态", requiredMode = Schema.RequiredMode.REQUIRED)
        String status,
        @Schema(description = "标题", requiredMode = Schema.RequiredMode.REQUIRED)
        String title,
        @Schema(description = "总费用", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal totalCost,
        @Schema(description = "分享令牌", requiredMode = Schema.RequiredMode.REQUIRED)
        String shareToken,
        @Schema(description = "出发日期", requiredMode = Schema.RequiredMode.REQUIRED)
        String startDate,
        @Schema(description = "总天数", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer totalDays,
        @Schema(description = "出行人数", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer travelers,
        @Schema(description = "目的地", requiredMode = Schema.RequiredMode.REQUIRED)
        List<String> destinations,
        @Schema(description = "预算", requiredMode = Schema.RequiredMode.REQUIRED)
        BudgetResponse budget,
        @Schema(description = "按天排期", requiredMode = Schema.RequiredMode.REQUIRED)
        List<DayPlanResponse> days,
        @Schema(description = "告警", requiredMode = Schema.RequiredMode.REQUIRED)
        List<WarningResponse> warnings,
        @Schema(description = "数据来源", requiredMode = Schema.RequiredMode.REQUIRED)
        List<EvidenceRefResponse> evidences,
        @Schema(description = "更新时间", requiredMode = Schema.RequiredMode.REQUIRED)
        String updateTime) {
}
