package com.travelagent.travelplanner.admin.api;

import com.travelagent.travelplanner.admin.application.AdminAuditService;
import com.travelagent.travelplanner.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDateTime;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 后台操作日志查询接口。 */
@RestController
@RequestMapping("/api/v1/admin/audit-logs")
@Tag(name = "后台审计日志", description = "管理员全量操作留痕查询")
public class AdminAuditLogController {

    private final AdminAuditService adminAuditService;

    /**
     * 创建审计日志控制器。
     *
     * @param adminAuditService 操作日志服务
     */
    public AdminAuditLogController(AdminAuditService adminAuditService) {
        this.adminAuditService = adminAuditService;
    }

    /**
     * 分页查询操作日志。
     *
     * @param actor 操作人账号关键字
     * @param action 动作关键字
     * @param from 起始时间
     * @param to 结束时间
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 日志分页结果
     */
    @GetMapping
    @PreAuthorize("hasAuthority('admin.audit.read')")
    @Operation(summary = "查询操作日志", description = "需要 admin.audit.read 权限；只记录后台写操作")
    public ApiResponse<AdminPageResponse<AdminAuditLogResponse>> list(
            @Parameter(description = "操作人账号关键字") @RequestParam(required = false) String actor,
            @Parameter(description = "动作关键字，如 PUT、审核") @RequestParam(required = false) String action,
            @Parameter(description = "起始时间")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @Parameter(description = "结束时间")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(AdminPageResponse.of(
                adminAuditService.page(actor, action, from, to, page, size), AdminAuditLogResponse::from));
    }
}
