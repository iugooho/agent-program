package com.travelagent.travelplanner.admin.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 审核决策请求。
 *
 * @param decision 结论：APPROVED / REJECTED
 * @param comment 审核意见
 */
public record ReviewDecisionRequest(
        @NotBlank
        @Pattern(regexp = "APPROVED|REJECTED", message = "结论只能是 APPROVED 或 REJECTED")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "APPROVED") String decision,
        @Size(max = 500)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String comment) {
}
