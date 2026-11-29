package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
/**
 * 单日排期。
 */
@Schema(name = "TripDayPlanResponse")
public record DayPlanResponse(
        @Schema(description = "第几天", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer dayNo,
        @Schema(description = "当天日期", requiredMode = Schema.RequiredMode.REQUIRED)
        String date,
        @Schema(description = "当天城市", requiredMode = Schema.RequiredMode.REQUIRED)
        String city,
        @Schema(description = "当天强度", requiredMode = Schema.RequiredMode.REQUIRED)
        String intensity,
        @Schema(description = "当晚住宿", requiredMode = Schema.RequiredMode.REQUIRED)
        HotelResponse hotel,
        @Schema(description = "交通段", requiredMode = Schema.RequiredMode.REQUIRED)
        TransportResponse transport,
        @Schema(description = "当天明细", requiredMode = Schema.RequiredMode.REQUIRED)
        List<ItineraryItemResponse> items,
        @Schema(description = "当天提示", requiredMode = Schema.RequiredMode.REQUIRED)
        String dayTips) {
}
