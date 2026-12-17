package com.travelagent.travelplanner.stats.api;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.stats.application.StatsSegmentService;
import com.travelagent.travelplanner.stats.domain.StatsSegmentModels;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户画像分组看板接口。
 *
 * <p>和大屏其它统计接口一样挂在 {@code /api/v1/admin/stats} 下，权限用 {@code admin.console.access}，
 * 前端进大屏时和其它卡片一起拉。</p>
 */
@RestController
@RequestMapping("/api/v1/admin/stats")
@Tag(name = "统计大屏", description = "大屏统计查询")
public class StatsSegmentController {

    private final StatsSegmentService segmentService;

    /**
     * 创建控制器。
     *
     * @param segmentService 画像分组服务
     */
    public StatsSegmentController(StatsSegmentService segmentService) {
        this.segmentService = segmentService;
    }

    /**
     * 查询用户画像分组。
     *
     * @return 各分组的用户数与占比
     */
    @GetMapping("/segments")
    @PreAuthorize("hasAuthority('admin.dashboard.access')")
    @Operation(summary = "用户画像分组", description = "按最近活跃程度分组，需要 admin.dashboard.access 权限")
    public ApiResponse<StatsSegmentResponses.SegmentOverview> segments() {
        StatsSegmentModels.SegmentView view = segmentService.overview();
        return ApiResponse.ok(new StatsSegmentResponses.SegmentOverview(
                view.totalUsers(),
                view.windowDays(),
                view.segments().stream()
                        .map(segment -> new StatsSegmentResponses.SegmentItem(
                                segment.segment(),
                                segment.label(),
                                segment.userCount(),
                                segment.eventCount(),
                                segment.avgEventCount(),
                                segment.share()))
                        .toList()));
    }
}
