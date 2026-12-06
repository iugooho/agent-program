package com.travelagent.travelplanner.rbac.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 套用权限包请求。
 *
 * @param confirmHighRisk 是否确认包内的高风险权限
 */
public record RbacPackageApplyRequest(
        @Schema(description = "包内含高风险权限时是否确认，默认不确认")
        Boolean confirmHighRisk) {
}
