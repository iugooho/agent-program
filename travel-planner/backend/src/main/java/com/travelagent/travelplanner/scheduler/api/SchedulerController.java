package com.travelagent.travelplanner.scheduler.api;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.scheduler.application.SchedulerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 定时任务运维接口。
 *
 * <p>只暴露「看」和「补跑一次」两件事：任务本身仍然由 {@code @Scheduled} 驱动，
 * 这里不提供动态改 cron，避免线上改错表达式把日结跑挂。</p>
 */
@RestController
@RequestMapping("/api/v1/admin/scheduled-jobs")
@Tag(name = "定时任务", description = "查看定时任务运行状态，必要时手动补跑一次")
public class SchedulerController {

    private final SchedulerService schedulerService;

    /**
     * 创建控制器。
     *
     * @param schedulerService 定时任务服务
     */
    public SchedulerController(SchedulerService schedulerService) {
        this.schedulerService = schedulerService;
    }

    /**
     * 列出全部定时任务。
     *
     * @return 任务清单与运行状态
     */
    @GetMapping
    @PreAuthorize("hasAuthority('admin.console.access')")
    @Operation(summary = "查看定时任务", description = "需要 admin.console.access 权限")
    public ApiResponse<List<ScheduledJobResponse>> list() {
        return ApiResponse.ok(schedulerService.list().stream().map(ScheduledJobResponse::from).toList());
    }

    /**
     * 手动补跑一次指定任务。
     *
     * @param key 任务标识，来自任务清单
     * @return 执行结果
     */
    @PostMapping("/{key}/run")
    @PreAuthorize("hasAuthority('admin.console.access')")
    @Operation(summary = "手动执行定时任务",
            description = "需要 admin.console.access 权限；只支持无参任务，同一任务同时只能有一个手动执行")
    public ApiResponse<ManualRunResponse> run(
            @Parameter(description = "任务标识，形如 StatsRealtimePublisher.push") @PathVariable String key) {
        return ApiResponse.ok(ManualRunResponse.from(schedulerService.runNow(key)));
    }
}
