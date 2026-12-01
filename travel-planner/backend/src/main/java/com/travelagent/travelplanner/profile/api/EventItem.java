package com.travelagent.travelplanner.profile.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;

/**
 * 单条行为事件上报。
 *
 * @param type 行为类型：VIEW / CLICK / LIKE / FAVORITE / SHARE / DWELL
 * @param targetType 对象类型：ATTRACTION / HOTEL / ITINERARY / PAGE
 * @param targetId 对象标识
 * @param targetName 对象名称，可选
 * @param dwellMs 停留毫秒，仅 DWELL 需要
 * @param clientTime 客户端发生时间，可选
 */
@Schema(description = "单条行为事件")
public record EventItem(
        @NotBlank
        @Size(max = 20)
        @Schema(example = "CLICK")
        String type,

        @NotBlank
        @Size(max = 20)
        @Schema(example = "ATTRACTION")
        String targetType,

        @NotBlank
        @Size(max = 64)
        @Schema(example = "1024")
        String targetId,

        @Size(max = 200)
        @Schema(example = "西湖")
        String targetName,

        @Min(0)
        @Max(86_400_000)
        Integer dwellMs,

        LocalDateTime clientTime) {
}
