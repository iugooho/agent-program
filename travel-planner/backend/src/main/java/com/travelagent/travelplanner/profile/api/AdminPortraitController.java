package com.travelagent.travelplanner.profile.api;

import com.travelagent.travelplanner.admin.api.AdminPageResponse;
import com.travelagent.travelplanner.admin.domain.AdminModels.PageResult;
import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.profile.application.AdminPortraitService;
import com.travelagent.travelplanner.profile.domain.PortraitUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台用户画像接口：列出有行为数据的用户，逐个查看画像。
 *
 * <p>权限沿用 {@code admin.user.read}，不新开授权点：能看用户名单的人，
 * 本来就该能看这些人自己点出来的兴趣，再拆一个权限只会增加配置负担。</p>
 */
@RestController
@RequestMapping("/api/v1/admin/portraits")
@PreAuthorize("hasAuthority('admin.user.read')")
@Tag(name = "后台用户画像", description = "按用户查看行为画像，用于运营选人、内容投放与问题排查")
public class AdminPortraitController {

    private final AdminPortraitService service;

    /**
     * 创建后台画像控制器。
     *
     * @param service 后台画像查询服务
     */
    public AdminPortraitController(AdminPortraitService service) {
        this.service = service;
    }

    /**
     * 分页查询用户画像概览。
     *
     * @param keyword 账号 / 昵称 / 邮箱关键字
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果
     */
    @GetMapping
    @Operation(summary = "分页查询用户画像", description = "需要 admin.user.read 权限；按累计行为数倒序")
    public ApiResponse<AdminPageResponse<PortraitUserResponse>> list(
            @Parameter(description = "账号 / 昵称 / 邮箱关键字") @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "12") int size) {
        PageResult<PortraitUser> result = service.page(keyword, page, size);
        return ApiResponse.ok(AdminPageResponse.of(result, PortraitUserResponse::from));
    }

    /**
     * 查看单个用户的完整画像。
     *
     * @param userId 用户主键
     * @return 画像详情
     */
    @GetMapping("/{userId}")
    @Operation(summary = "查看某个用户的画像", description = "需要 admin.user.read 权限")
    public ApiResponse<PortraitUserResponse.DetailResponse> detail(
            @Parameter(description = "用户主键") @PathVariable long userId) {
        return ApiResponse.ok(
                PortraitUserResponse.DetailResponse.from(service.detail(userId)));
    }
}
