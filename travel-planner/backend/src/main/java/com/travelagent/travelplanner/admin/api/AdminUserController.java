package com.travelagent.travelplanner.admin.api;

import com.travelagent.travelplanner.admin.application.AdminUserService;
import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 后台用户管理接口。 */
@RestController
@RequestMapping("/api/v1/admin/users")
@Tag(name = "后台用户管理", description = "查询账号、启用或禁用账号")
public class AdminUserController {

    private final AdminUserService adminUserService;

    /**
     * 创建用户管理控制器。
     *
     * @param adminUserService 用户管理服务
     */
    public AdminUserController(AdminUserService adminUserService) {
        this.adminUserService = adminUserService;
    }

    /**
     * 分页查询后台用户。
     *
     * @param keyword 账号 / 邮箱 / 昵称关键字
     * @param status 状态过滤
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 用户分页结果
     */
    @GetMapping
    @PreAuthorize("hasAuthority('admin.user.read')")
    @Operation(summary = "分页查询用户", description = "需要 admin.user.read 权限")
    public ApiResponse<AdminPageResponse<AdminUserResponse>> list(
            @Parameter(description = "账号 / 邮箱 / 昵称关键字") @RequestParam(required = false) String keyword,
            @Parameter(description = "状态：ACTIVE / DISABLED") @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(AdminPageResponse.of(
                adminUserService.page(keyword, status, page, size), AdminUserResponse::from));
    }

    /**
     * 启用或禁用账号。
     *
     * @param userId 目标用户主键
     * @param request 目标状态
     * @param authentication 当前认证信息
     * @return 更新后的用户
     */
    @PutMapping("/{userId}/status")
    @PreAuthorize("hasAuthority('admin.user.manage')")
    @Operation(summary = "启用或禁用账号", description = "需要 admin.user.manage 权限，不能操作自己的账号")
    public ApiResponse<AdminUserResponse> updateStatus(
            @PathVariable long userId,
            @Valid @RequestBody UpdateUserStatusRequest request,
            Authentication authentication) {
        AuthenticatedUser actor = AdminCurrentUser.require(authentication);
        return ApiResponse.ok(AdminUserResponse.from(
                adminUserService.updateStatus(userId, request.status(), actor)));
    }
}
