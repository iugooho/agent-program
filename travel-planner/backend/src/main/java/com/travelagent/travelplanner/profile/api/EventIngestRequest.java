package com.travelagent.travelplanner.profile.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 批量事件上报请求。
 *
 * @param events 事件列表，单次最多 20 条
 */
@Schema(description = "批量上报行为事件")
public record EventIngestRequest(
        @NotEmpty
        @Size(max = 20)
        List<@Valid EventItem> events) {
}
