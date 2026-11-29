package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
/**
 * 跨城或长途交通段。
 */
@Schema(name = "TransportResponse")
public record TransportResponse(
        @Schema(description = "方式", requiredMode = Schema.RequiredMode.REQUIRED)
        String mode,
        @Schema(description = "出发城市", requiredMode = Schema.RequiredMode.REQUIRED)
        String fromCity,
        @Schema(description = "到达城市", requiredMode = Schema.RequiredMode.REQUIRED)
        String toCity,
        @Schema(description = "出发时间", requiredMode = Schema.RequiredMode.REQUIRED)
        String departTime,
        @Schema(description = "到达时间", requiredMode = Schema.RequiredMode.REQUIRED)
        String arriveTime,
        @Schema(description = "耗时（分钟）", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer durationMinutes,
        @Schema(description = "费用", requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal cost,
        @Schema(description = "备注", requiredMode = Schema.RequiredMode.REQUIRED)
        String notes) {
}
