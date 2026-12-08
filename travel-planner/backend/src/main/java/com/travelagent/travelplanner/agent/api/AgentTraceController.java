package com.travelagent.travelplanner.agent.api;

import com.travelagent.travelplanner.agent.application.AgentTraceService;
import com.travelagent.travelplanner.agent.application.AgentTraceService.AgentReplayView;
import com.travelagent.travelplanner.agent.application.AgentTraceService.AgentTraceView;
import com.travelagent.travelplanner.api.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

import org.springframework.validation.annotation.Validated;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 智能体调试台的对外接口：按行程查轨迹、按轨迹回放。
 *
 * <p>和 {@code /internal/v1/agent/runs/{runId}/traces} 的分工要说清：
 * 内部接口给运维按 run 排查，不鉴权、不进契约；这里给前端调试台用，走登录鉴权、进 openapi.json。
 * 两者读的是同一张 {@code agent_traces}，区别只在查询维度和暴露面。</p>
 */
@RestController
@RequestMapping("/api/v1/agent")
@Validated
@Tag(name = "智能体调试", description = "轨迹查询与回放")
@PreAuthorize("hasAuthority('trip.read')")
public class AgentTraceController {

    private final AgentTraceService agentTraceService;

    /**
     * 构造控制器。
     *
     * @param agentTraceService 轨迹服务
     */
    public AgentTraceController(AgentTraceService agentTraceService) {
        this.agentTraceService = agentTraceService;
    }

    /**
     * 查一个行程的全部轨迹。
     *
     * @param tripId 行程标识
     * @return 轨迹列表，按写入顺序
     */
    @GetMapping("/trips/{tripId}/traces")
    @Operation(summary = "按行程查智能体轨迹", description = "返回该行程历次 run 的全部 Agent 执行记录")
    public ApiResponse<List<AgentTraceView>> traces(@PathVariable @NotBlank @Size(max = 64) String tripId) {
        return ApiResponse.ok(agentTraceService.listByTrip(tripId));
    }

    /**
     * 按 runId 查一次运行的全部轨迹。
     *
     * <p>调试台支持直接粘贴 runId 或从“运行日志”跳转过来，不必先知道 tripId。</p>
     *
     * @param runId run 标识
     * @return 轨迹列表，按写入顺序
     */
    @GetMapping("/runs/{runId}/traces")
    @Operation(summary = "按 runId 查智能体轨迹", description = "返回一次运行的全部 Agent/工具轨迹，供调试台按 runId 检索")
    public ApiResponse<List<AgentTraceView>> runTraces(@PathVariable @NotBlank @Size(max = 64) String runId) {
        return ApiResponse.ok(agentTraceService.listByRun(runId));
    }

    /**
     * 回放一条轨迹。
     *
     * @param traceId 轨迹主键
     * @return 目标轨迹 + 同 run 时间线
     */
    @GetMapping("/replay/{traceId}")
    @Operation(summary = "回放一条智能体轨迹", description = "返回该条轨迹本身与其所在 run 的完整时间线")
    public ApiResponse<AgentReplayView> replay(@PathVariable @Positive long traceId) {
        return ApiResponse.ok(agentTraceService.replay(traceId));
    }
}
