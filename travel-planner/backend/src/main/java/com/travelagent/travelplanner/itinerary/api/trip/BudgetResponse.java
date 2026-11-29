package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
/**
 * 预算五类与总额。
 */
@Schema(name = "BudgetResponse")
public record BudgetResponse(
        @Schema(description = "交通", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal transport,
        @Schema(description = "住宿", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal accommodation,
        @Schema(description = "门票", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal tickets,
        @Schema(description = "餐饮", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal meals,
        @Schema(description = "其他", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal others,
        @Schema(description = "总额", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal total,
        @Schema(description = "人均", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal perPerson,
        @Schema(description = "预算上限", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal budgetLimit,
        @Schema(description = "是否超预算", requiredMode = Schema.RequiredMode.REQUIRED)
        Boolean overBudget,
        @Schema(description = "可替换组合建议", requiredMode = Schema.RequiredMode.REQUIRED)
        List<String> suggestions) {
}
