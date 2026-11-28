package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
/**
 * 行程明细项。
 */
@Schema(name = "TripItineraryItemResponse")
public record ItineraryItemResponse(
        @Schema(description = "明细主键", requiredMode = Schema.RequiredMode.REQUIRED)
        Long id,
        @Schema(description = "日内顺序", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer seq,
        @Schema(description = "类型：ATTRACTION/MEAL/TRANSPORT/HOTEL/REST/SHOPPING/SERVICE",
                requiredMode = Schema.RequiredMode.REQUIRED)
        String type,
        @Schema(description = "标题", requiredMode = Schema.RequiredMode.REQUIRED)
        String title,
        @Schema(description = "开始时间 HH:mm", requiredMode = Schema.RequiredMode.REQUIRED)
        String startTime,
        @Schema(description = "结束时间 HH:mm", requiredMode = Schema.RequiredMode.REQUIRED)
        String endTime,
        @Schema(description = "地点", requiredMode = Schema.RequiredMode.REQUIRED)
        String location,
        @Schema(description = "费用", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal cost,
        @Schema(description = "是否为固定项（重算时不移动）", requiredMode = Schema.RequiredMode.REQUIRED)
        Boolean fixed,
        @Schema(description = "备注", requiredMode = Schema.RequiredMode.REQUIRED)
        String notes) {
}
