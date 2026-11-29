package com.travelagent.travelplanner.agent.api.internal;

import java.util.List;

import com.travelagent.travelplanner.agent.application.AgentTraceService;
import com.travelagent.travelplanner.agent.application.AgentTraceService.AgentTraceView;
import com.travelagent.travelplanner.api.ApiResponse;

import io.swagger.v3.oas.annotations.Hidden;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 轨迹回放：按 run 查每个 Agent 那一轮的耗时、状态和降级原因。
 *
 * <p>定位是调试台的后端，所以放 {@code /internal/**}：不进 openapi、不给前端契约背负担。
 * 与 SSE 事件流的区别要说清——事件流是"过程"，断线即丢；轨迹表是"结果"，跑完还在。</p>
 */
@RestController
@RequestMapping("/internal/v1/agent/runs")
@Validated
@Hidden
public class InternalAgentTraceController {

    private final AgentTraceService agentTraceService;

    /**
     * 构造控制器。
     *
     * @param agentTraceService 轨迹服务
     */
    public InternalAgentTraceController(AgentTraceService agentTraceService) {
        this.agentTraceService = agentTraceService;
    }

    /**
     * 查一个 run 的全部轨迹。
     *
     * @param runId run 标识
     * @return 轨迹列表，按写入顺序
     */
    @GetMapping("/{runId}/traces")
    public ApiResponse<List<AgentTraceView>> traces(@PathVariable @NotBlank @Size(max = 64) String runId) {
        return ApiResponse.ok(agentTraceService.listByRun(runId));
    }
}
