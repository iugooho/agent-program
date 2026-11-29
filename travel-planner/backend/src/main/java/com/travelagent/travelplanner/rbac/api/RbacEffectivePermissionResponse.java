package com.travelagent.travelplanner.rbac.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * 用户最终生效的权限。多角色按并集计算，超级管理员直接拥有全部权限。
 *
 * @param userId 用户主键
 * @param username 登录账号
 * @param nickname 昵称
 * @param roles 生效角色
 * @param permissionGroups 并集后的权限，按业务模块分组
 * @param permissionCount 并集权限数量
 */
public record RbacEffectivePermissionResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long userId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String username,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String nickname,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        List<RbacAssignedRoleResponse> roles,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        List<RbacPermissionGroupResponse> permissionGroups,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int permissionCount) {
}
