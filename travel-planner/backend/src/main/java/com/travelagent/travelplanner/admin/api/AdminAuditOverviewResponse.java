package com.travelagent.travelplanner.admin.api;

import com.travelagent.travelplanner.admin.domain.AdminModels.AuditOverview;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 审计中心概览统计。
 *
 * @param total 日志总数
 * @param successCount 2xx 响应数量
 * @param clientErrorCount 4xx 响应数量
 * @param serverErrorCount 5xx 响应数量
 * @param distinctActors 操作人数量
 */
public record AdminAuditOverviewResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long total,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long successCount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long clientErrorCount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long serverErrorCount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long distinctActors) {

    /**
     * 由领域模型转换。
     *
     * @param overview 领域概览
     * @return 响应
     */
    public static AdminAuditOverviewResponse from(AuditOverview overview) {
        return new AdminAuditOverviewResponse(
                overview.total(),
                overview.successCount(),
                overview.clientErrorCount(),
                overview.serverErrorCount(),
                overview.distinctActors());
    }
}
