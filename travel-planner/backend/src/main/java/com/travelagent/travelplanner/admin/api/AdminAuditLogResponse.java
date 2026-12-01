package com.travelagent.travelplanner.admin.api;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.travelagent.travelplanner.admin.domain.AdminModels.AuditLog;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

/**
 * 后台操作日志项。
 *
 * @param id 主键
 * @param actorId 操作人主键
 * @param actorName 操作人账号
 * @param actorRole 操作人角色
 * @param action 动作
 * @param targetType 目标类型
 * @param targetId 目标主键
 * @param detail 细节
 * @param httpMethod 请求方法
 * @param path 请求路径
 * @param statusCode HTTP 状态码
 * @param clientIp 客户端 IP
 * @param createTime 发生时间
 */
public record AdminAuditLogResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long actorId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String actorName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String actorRole,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String action,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String targetType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String targetId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String detail,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String httpMethod,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String path,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Integer statusCode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String clientIp,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime createTime) {

    /**
     * 由领域模型转换。
     *
     * @param log 领域模型
     * @return 响应
     */
    public static AdminAuditLogResponse from(AuditLog log) {
        return new AdminAuditLogResponse(
                log.id(),
                log.actorId(),
                log.actorName(),
                log.actorRole(),
                log.action(),
                log.targetType(),
                log.targetId(),
                log.detail(),
                log.httpMethod(),
                log.path(),
                log.statusCode(),
                log.clientIp(),
                log.createTime());
    }
}
