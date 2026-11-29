package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
/**
 * 分享链接。
 */
@Schema(name = "ShareResponse")
public record ShareResponse(
        @Schema(description = "分享令牌", requiredMode = Schema.RequiredMode.REQUIRED)
        String shareToken,
        @Schema(description = "分享地址", requiredMode = Schema.RequiredMode.REQUIRED)
        String shareUrl) {
}
