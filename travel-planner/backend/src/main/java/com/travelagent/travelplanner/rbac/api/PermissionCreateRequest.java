package com.travelagent.travelplanner.rbac.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 创建自定义权限点请求。
 *
 * <p>按「模块 × 方法」建权：模块键决定权限码前缀，方法名是权限码最后一段，
 * 最终编码由服务端拼成 {@code moduleKey.action}，后台不再手写整串权限码。
 *
 * @param moduleKey 模块键，例如 trip、tool、admin.user
 * @param action 方法名，例如 export、create
 * @param name 权限名称
 * @param type 权限类型
 * @param parentId 父权限主键
 * @param routePath 对应前端路由
 * @param riskLevel 风险等级
 * @param description 权限说明
 */
public record PermissionCreateRequest(
        @NotBlank
        @Size(max = 60)
        @Pattern(
                regexp = "^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)*$",
                message = "moduleKey 必须为点分隔的小写模块键")
        @Schema(example = "trip") String moduleKey,
        @NotBlank
        @Size(max = 40)
        @Pattern(regexp = "^[a-z][a-z0-9_]*$", message = "action 必须为小写方法名")
        @Schema(example = "export") String action,
        @NotBlank @Size(max = 100) String name,
        @NotBlank
        @Pattern(regexp = "MENU|PAGE|BUTTON|API", message = "type 必须为 MENU、PAGE、BUTTON 或 API")
        @Schema(example = "BUTTON") String type,
        Long parentId,
        @Size(max = 200) String routePath,
        @Pattern(regexp = "LOW|MEDIUM|HIGH", message = "riskLevel 必须为 LOW、MEDIUM 或 HIGH")
        @Schema(example = "LOW") String riskLevel,
        @Size(max = 500) String description) {
}
