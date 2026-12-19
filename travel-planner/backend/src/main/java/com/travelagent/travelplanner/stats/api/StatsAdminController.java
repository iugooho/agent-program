package com.travelagent.travelplanner.stats.api;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.stats.application.StatsAggregationFacade;
import com.travelagent.travelplanner.stats.application.StatsService;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 后台数据大屏接口：只读汇总表，参数限定在合理的展示范围内。 */
@RestController
@RequestMapping("/api/v1/admin/stats")
@Tag(name = "统计大屏", description = "后台数据大屏的汇总、趋势与榜单")
public class StatsAdminController {

    private final StatsService statsService;
    private final StatsAggregationFacade statsAggregationFacade;

    /**
     * 创建控制器。
     *
     * @param statsService 大屏读服务
     * @param statsAggregationFacade 手动聚合入口
     */
    public StatsAdminController(StatsService statsService, StatsAggregationFacade statsAggregationFacade) {
        this.statsService = statsService;
        this.statsAggregationFacade = statsAggregationFacade;
    }

    /**
     * 大屏总览。
     *
     * @return 当天汇总与热门目的地
     */
    @GetMapping("/overview")
    @Operation(summary = "大屏总览：当天核心指标与热门目的地")
    @PreAuthorize("hasAuthority('admin.dashboard.access')")
    public ApiResponse<StatsResponses.Overview> overview() {
        StatsService.StatsOverview overview = statsService.overview();
        StatsModels.Daily daily = overview.daily();
        List<StatsResponses.RankItem> cities = overview.topCities().stream()
                .map(item -> new StatsResponses.RankItem(item.dimKey(), item.cnt()))
                .toList();
        return ApiResponse.ok(new StatsResponses.Overview(daily.statDate().toString(), daily.uv(),
                daily.newUserCnt(), daily.conversationCnt(), daily.tripCnt(), daily.exportCnt(),
                daily.conversionRate(), daily.avgGenerateMs(), daily.toolSuccessRate(),
                daily.degradedCnt(), cities, overview.onlineUsers()));
    }

    /**
     * 近 N 天趋势。
     *
     * @param days 天数，默认 7，最大 90
     * @return 趋势点
     */
    @GetMapping("/trend")
    @Operation(summary = "大屏趋势：近 N 天核心指标折线")
    @PreAuthorize("hasAuthority('admin.dashboard.access')")
    public ApiResponse<StatsResponses.Trend> trend(
            @RequestParam(defaultValue = "7") int days) {
        int span = Math.max(1, Math.min(days, 90));
        List<StatsResponses.TrendPoint> points = statsService.trend(span).stream()
                .map(point -> new StatsResponses.TrendPoint(point.statDate().toString(), point.uv(),
                        point.conversationCnt(), point.tripCnt(), point.exportCnt(),
                        point.conversionRate()))
                .toList();
        return ApiResponse.ok(new StatsResponses.Trend(span, points));
    }

    /**
     * 榜单。
     *
     * @param dim 维度，CITY 或 EXPORT_TYPE
     * @param limit 条数，默认 10
     * @param days 统计天数：1 = 今天（默认），大于 1 = 近 N 天累计
     * @return 榜单
     */
    @GetMapping("/top")
    @Operation(summary = "大屏榜单：热门目的地或导出格式 Top N（days=1 今天，days>1 近 N 天累计）")
    @PreAuthorize("hasAuthority('admin.dashboard.access')")
    public ApiResponse<List<StatsResponses.RankItem>> top(
            @RequestParam(defaultValue = "CITY") String dim,
            @RequestParam(defaultValue = "10") int limit,
            @RequestParam(defaultValue = "1") int days) {
        String dimType = "EXPORT_TYPE".equalsIgnoreCase(dim) ? StatsModels.DIM_EXPORT_TYPE : StatsModels.DIM_CITY;
        List<StatsResponses.RankItem> items = statsService.rank(dimType, limit, days).stream()
                .map(item -> new StatsResponses.RankItem(item.dimKey(), item.cnt()))
                .toList();
        return ApiResponse.ok(items);
    }

    /**
     * 智能体环节耗时。
     *
     * @param limit 条数，默认 10
     * @return 环节耗时
     */
    @GetMapping("/agent-perf")
    @Operation(summary = "大屏环节耗时：智能体各步骤执行次数与平均耗时")
    @PreAuthorize("hasAuthority('admin.dashboard.access')")
    public ApiResponse<List<StatsResponses.StepPerf>> agentPerf(
            @RequestParam(defaultValue = "10") int limit) {
        List<StatsResponses.StepPerf> items = statsService.stepPerf(limit).stream()
                .map(item -> new StatsResponses.StepPerf(item.stepName(), item.totalCnt(), item.avgMs()))
                .toList();
        return ApiResponse.ok(items);
    }

    /**
     * 手动触发某天聚合，答辩现场和压测前用来立刻出数。
     *
     * @param date 统计日期，默认当天
     * @return 聚合结果
     */
    @PostMapping("/aggregate")
    @Operation(summary = "手动触发某天聚合，用于答辩现场补数")
    @PreAuthorize("hasAuthority('admin.dashboard.access')")
    public ApiResponse<StatsResponses.Aggregate> aggregate(
            @RequestParam(required = false) String date) {
        LocalDate statDate = parseDate(date);
        StatsModels.Daily daily = statsAggregationFacade.aggregate(statDate);
        return ApiResponse.ok(new StatsResponses.Aggregate(statDate.toString(),
                daily.tripCnt(), daily.conversationCnt()));
    }

    private static LocalDate parseDate(String date) {
        if (date == null || date.isBlank()) {
            return LocalDate.now();
        }
        try {
            return LocalDate.parse(date);
        } catch (DateTimeParseException exception) {
            return LocalDate.now();
        }
    }
}
