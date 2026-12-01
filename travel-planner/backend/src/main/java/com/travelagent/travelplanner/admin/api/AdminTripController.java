package com.travelagent.travelplanner.admin.api;

import com.travelagent.travelplanner.admin.application.AdminTripService;
import com.travelagent.travelplanner.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 后台行程浏览接口：只读，不做修改与删除。 */
@RestController
@RequestMapping("/api/v1/admin/trips")
@Tag(name = "后台行程浏览", description = "全站行程分页与单个行程报文查看")
public class AdminTripController {

    private final AdminTripService adminTripService;

    /**
     * 创建行程浏览控制器。
     *
     * @param adminTripService 行程浏览服务
     */
    public AdminTripController(AdminTripService adminTripService) {
        this.adminTripService = adminTripService;
    }

    /**
     * 分页查询全站行程。
     *
     * @param keyword 所属用户账号关键字
     * @param mode 生成模式过滤
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 行程分页结果
     */
    @GetMapping
    @PreAuthorize("hasAuthority('admin.console.access')")
    @Operation(summary = "分页查询行程", description = "需要 admin.console.access 权限")
    public ApiResponse<AdminPageResponse<AdminTripResponse>> list(
            @Parameter(description = "所属用户账号关键字") @RequestParam(required = false) String keyword,
            @Parameter(description = "生成模式") @RequestParam(required = false) String mode,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(AdminPageResponse.of(
                adminTripService.page(keyword, mode, page, size), AdminTripResponse::from));
    }

    /**
     * 查看单个行程的完整报文。
     *
     * @param tripId 行程主键
     * @return 行程详情
     */
    @GetMapping("/{tripId}")
    @PreAuthorize("hasAuthority('admin.console.access')")
    @Operation(summary = "查看行程详情", description = "需要 admin.console.access 权限，返回请求与行程报文")
    public ApiResponse<AdminTripDetailResponse> detail(@PathVariable long tripId) {
        return ApiResponse.ok(AdminTripDetailResponse.from(adminTripService.detail(tripId)));
    }
}
