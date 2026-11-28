package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
/**
 * 当晚住宿快照。
 */
@Schema(name = "HotelResponse")
public record HotelResponse(
        @Schema(description = "酒店名", requiredMode = Schema.RequiredMode.REQUIRED)
        String name,
        @Schema(description = "地址", requiredMode = Schema.RequiredMode.REQUIRED)
        String address,
        @Schema(description = "每晚价格", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal nightlyCost,
        @Schema(description = "入住日期", requiredMode = Schema.RequiredMode.REQUIRED)
        String checkInDate,
        @Schema(description = "退房日期", requiredMode = Schema.RequiredMode.REQUIRED)
        String checkOutDate,
        @Schema(description = "备注", requiredMode = Schema.RequiredMode.REQUIRED)
        String notes) {
}
