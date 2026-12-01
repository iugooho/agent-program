package com.travelagent.travelplanner.admin.api;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.travelagent.travelplanner.admin.domain.AdminModels.AdminUser;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

/**
 * 后台用户列表项。
 *
 * @param id 用户主键
 * @param username 登录账号
 * @param nickname 昵称
 * @param email 邮箱
 * @param role 主角色
 * @param status 状态：ACTIVE / DISABLED / DELETED
 * @param createTime 注册时间
 * @param lastLoginTime 最近登录时间
 */
public record AdminUserResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String username,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String nickname,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String email,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String role,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime createTime,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime lastLoginTime) {

    /**
     * 由领域模型转换。
     *
     * @param user 领域模型
     * @return 响应
     */
    public static AdminUserResponse from(AdminUser user) {
        return new AdminUserResponse(
                user.id(),
                user.username(),
                user.nickname(),
                user.email(),
                user.role(),
                user.status(),
                user.createTime(),
                user.lastLoginTime());
    }
}
