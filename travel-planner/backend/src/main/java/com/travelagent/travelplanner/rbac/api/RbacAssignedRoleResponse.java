package com.travelagent.travelplanner.rbac.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 用户身上的一个生效角色。
 *
 * @param id 角色主键
 * @param code 角色编码
 * @param name 角色名称
 * @param builtIn 是否内置角色
 * @param dataScope 数据范围
 */
public record RbacAssignedRoleResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean builtIn,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String dataScope) {
}
