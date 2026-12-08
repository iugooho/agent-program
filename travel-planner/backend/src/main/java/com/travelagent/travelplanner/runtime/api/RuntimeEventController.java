package com.travelagent.travelplanner.runtime.api;

import java.time.LocalDateTime;
import java.util.List;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.runtime.application.RuntimeEventService;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeAlertRow;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeEventPage;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeEventQuery;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeEventView;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeGroupRow;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeRunSummary;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 企业后台“运行日志”接口：统一查询 Agent、工具、外部数据源的运行事件。
 *
 * <p>数据来自 {@code runtime_events}（V36），Python agent_core 事件与 Java tool_calls
 * 都在里面。列表支持时间、用户、行程、runId、Agent、工具、状态、原因、关键字筛选，
 * 详情与同 run 时间线用于“指标 → 日志 → 轨迹”下钻。</p>
 */
@RestController
@RequestMapping("/api/v1/admin/runtime-events")
@Tag(name = "运行日志", description = "Agent、工具、外部数据源、降级、超时与失败的统一运行事件查询")
public class RuntimeEventController {

    private final RuntimeEventService runtimeEventService;

    /**
     * 构造控制器。
     *
     * @param runtimeEventService 运行事件服务
     */
    public RuntimeEventController(RuntimeEventService runtimeEventService) {
        this.runtimeEventService = runtimeEventService;
    }

    /**
     * 分页查询运行事件。
     *
     * @param from 起始时间，缺省为今天零点
     * @param to 结束时间，缺省为当前时间
     * @param userId 用户 ID
     * @param tripId 行程 ID
     * @param runId run ID
     * @param agentName Agent 名
     * @param toolName 工具名
     * @param status 状态：ok/degraded/failed/timeout
     * @param eventType 事件类型：AGENT_STEP/TOOL_CALL
     * @param eventSource 来源：PYTHON_AGENT/JAVA_TOOL
     * @param reasonCode 原因码
     * @param degraded 是否只看降级
     * @param keyword 关键字
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果
     */
    @GetMapping
    @PreAuthorize("hasAuthority('runtime.log.read')")
    @Operation(summary = "查询运行日志", description = "需要 runtime.log.read 权限；默认只看今天，支持多维度筛选")
    public ApiResponse<RuntimeEventPage> list(
            @Parameter(description = "起始时间，缺省为今天零点")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @Parameter(description = "结束时间，缺省为当前时间")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String tripId,
            @RequestParam(required = false) String runId,
            @RequestParam(required = false) String agentName,
            @RequestParam(required = false) String toolName,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) String eventSource,
            @RequestParam(required = false) String reasonCode,
            @RequestParam(required = false) Boolean degraded,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        LocalDateTime effectiveFrom = from != null ? from : RuntimeEventService.todayStart();
        LocalDateTime effectiveTo = to != null ? to : LocalDateTime.now();
        RuntimeEventQuery query = new RuntimeEventQuery(effectiveFrom, effectiveTo, userId, tripId, runId,
                agentName, toolName, status, eventType, eventSource, reasonCode, degraded, keyword, page, size);
        return ApiResponse.ok(runtimeEventService.page(query));
    }

    /**
     * 最近运行列表，供智能体调试台选择。
     *
     * @param limit 最多条数，默认 20
     * @param keyword runId/tripId 关键字
     * @return 运行汇总
     */
    @GetMapping("/recent-runs")
    @PreAuthorize("hasAuthority('runtime.log.read')")
    @Operation(summary = "最近运行列表", description = "需要 runtime.log.read 权限；按 runId 聚合最近的运行")
    public ApiResponse<List<RuntimeRunSummary>> recentRuns(
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(runtimeEventService.recentRuns(limit, keyword));
    }

    /**
     * 按维度分组统计，供大屏下钻后的“按工具/原因/Agent 分组”。
     *
     * @param groupBy 分组维度：toolName/reasonCode/agentName/eventSource/status
     * @param from 起始时间
     * @param to 结束时间
     * @param userId 用户 ID
     * @param tripId 行程 ID
     * @param runId run ID
     * @param agentName Agent 名
     * @param toolName 工具名
     * @param status 状态
     * @param eventType 事件类型
     * @param eventSource 来源
     * @param reasonCode 原因码
     * @param degraded 是否只看降级
     * @param keyword 关键字
     * @return 分组行
     */
    @GetMapping("/groups")
    @PreAuthorize("hasAuthority('runtime.log.read')")
    @Operation(summary = "运行事件分组统计", description = "需要 runtime.log.read 权限；按工具/原因/Agent/来源/状态分组")
    public ApiResponse<List<RuntimeGroupRow>> groups(
            @RequestParam(defaultValue = "toolName") String groupBy,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String tripId,
            @RequestParam(required = false) String runId,
            @RequestParam(required = false) String agentName,
            @RequestParam(required = false) String toolName,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) String eventSource,
            @RequestParam(required = false) String reasonCode,
            @RequestParam(required = false) Boolean degraded,
            @RequestParam(required = false) String keyword) {
        LocalDateTime effectiveFrom = from != null ? from : RuntimeEventService.todayStart();
        LocalDateTime effectiveTo = to != null ? to : LocalDateTime.now();
        RuntimeEventQuery query = new RuntimeEventQuery(effectiveFrom, effectiveTo, userId, tripId, runId,
                agentName, toolName, status, eventType, eventSource, reasonCode, degraded, keyword, 1, 50);
        return ApiResponse.ok(runtimeEventService.groups(query, groupBy));
    }

    /**
     * 查询短时间窗口内重复异常的工具告警。
     *
     * @param windowMinutes 时间窗口，默认 15 分钟
     * @param threshold 最少异常次数，默认 3 次
     * @return 告警行
     */
    @GetMapping("/alerts")
    @PreAuthorize("hasAuthority('runtime.log.read')")
    @Operation(summary = "运行异常告警", description = "需要 runtime.log.read 权限；返回窗口内重复降级、失败或超时的工具")
    public ApiResponse<List<RuntimeAlertRow>> alerts(
            @RequestParam(defaultValue = "15") int windowMinutes,
            @RequestParam(defaultValue = "3") int threshold) {
        return ApiResponse.ok(runtimeEventService.alerts(windowMinutes, threshold));
    }

    /**
     * 同一 run 的完整事件时间线。
     *
     * @param runId run ID
     * @return 事件列表
     */
    @GetMapping("/runs/{runId}/timeline")
    @PreAuthorize("hasAuthority('runtime.replay')")
    @Operation(summary = "运行时间线", description = "需要 runtime.replay 权限；返回同一 run 的全部事件")
    public ApiResponse<List<RuntimeEventView>> timeline(@PathVariable String runId) {
        return ApiResponse.ok(runtimeEventService.timeline(runId));
    }

    /**
     * 单条运行事件详情。
     *
     * @param id 事件主键
     * @return 事件详情
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('runtime.log.detail')")
    @Operation(summary = "运行事件详情", description = "需要 runtime.log.detail 权限；含结构化原因与全部关联标识")
    public ApiResponse<RuntimeEventView> detail(@PathVariable long id) {
        return ApiResponse.ok(runtimeEventService.detail(id));
    }
}
