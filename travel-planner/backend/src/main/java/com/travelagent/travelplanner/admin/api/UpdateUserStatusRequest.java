package com.travelagent.travelplanner.admin.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 修改账号状态请求。
 *
 * @param status 目标状态：ACTIVE / DISABLED
 */
public record UpdateUserStatusRequest(
        @NotBlank
        @Pattern(regexp = "ACTIVE|DISABLED", message = "状态只能是 ACTIVE 或 DISABLED")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "DISABLED") String status) {
}
