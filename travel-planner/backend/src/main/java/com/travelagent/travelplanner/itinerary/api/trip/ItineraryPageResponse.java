package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
/**
 * keyset 分页结果。
 */
@Schema(name = "ItineraryPageResponse")
public record ItineraryPageResponse(
        @Schema(description = "当前页", requiredMode = Schema.RequiredMode.REQUIRED)
        List<ItinerarySummaryResponse> items,
        @Schema(description = "下一页游标，空表示没有更多", requiredMode = Schema.RequiredMode.REQUIRED)
        Long nextCursor,
        @Schema(description = "是否还有更多", requiredMode = Schema.RequiredMode.REQUIRED)
        Boolean hasMore) {
}
