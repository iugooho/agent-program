package com.travelagent.travelplanner.admin.api;

import com.travelagent.travelplanner.admin.application.AdminReviewService;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 内容审核接口。 */
@RestController
@RequestMapping("/api/v1/admin/reviews")
@Tag(name = "后台内容审核", description = "提交审核记录、通过或驳回")
public class AdminReviewController {

    private final AdminReviewService adminReviewService;

    /**
     * 创建审核控制器。
     *
     * @param adminReviewService 审核服务
     */
    public AdminReviewController(AdminReviewService adminReviewService) {
        this.adminReviewService = adminReviewService;
    }

    /**
     * 分页查询审核记录。
     *
     * @param status 状态过滤
     * @param targetType 对象类型过滤
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 审核记录分页结果
     */
    @GetMapping
    @PreAuthorize("hasAuthority('admin.review.read')")
    @Operation(summary = "分页查询审核记录", description = "需要 admin.review.read 权限")
    public ApiResponse<AdminPageResponse<AdminReviewResponse>> list(
            @Parameter(description = "状态：PENDING / APPROVED / REJECTED") @RequestParam(required = false) String status,
            @Parameter(description = "对象类型，如 ITINERARY") @RequestParam(required = false) String targetType,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(AdminPageResponse.of(
                adminReviewService.page(status, targetType, page, size), AdminReviewResponse::from));
    }

    /**
     * 提交一条待审记录。
     *
     * @param request 提交内容
     * @param authentication 当前认证信息
     * @return 新建的记录
     */
    @PostMapping
    @PreAuthorize("hasAuthority('admin.review.manage')")
    @Operation(summary = "提交审核记录", description = "需要 admin.review.manage 权限")
    public ApiResponse<AdminReviewResponse> submit(
            @Valid @RequestBody ReviewSubmitRequest request,
            Authentication authentication) {
        AuthenticatedUser actor = AdminCurrentUser.require(authentication);
        return ApiResponse.ok(AdminReviewResponse.from(adminReviewService.submit(
                request.targetType(), request.targetId(), request.title(), request.summary(), actor)));
    }

    /**
     * 审核：通过或驳回。
     *
     * @param reviewId 记录主键
     * @param request 决策内容
     * @param authentication 当前认证信息
     * @return 处理后的记录
     */
    @PostMapping("/{reviewId}/decision")
    @PreAuthorize("hasAuthority('admin.review.manage')")
    @Operation(summary = "通过或驳回审核", description = "只有待审记录可以被处理，重复处理会被拒绝")
    public ApiResponse<AdminReviewResponse> decide(
            @PathVariable long reviewId,
            @Valid @RequestBody ReviewDecisionRequest request,
            Authentication authentication) {
        AuthenticatedUser actor = AdminCurrentUser.require(authentication);
        return ApiResponse.ok(AdminReviewResponse.from(adminReviewService.decide(
                reviewId, request.decision(), request.comment(), actor)));
    }
}
