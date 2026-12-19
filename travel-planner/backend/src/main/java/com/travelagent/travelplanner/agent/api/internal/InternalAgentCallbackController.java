package com.travelagent.travelplanner.agent.api.internal;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.travelagent.travelplanner.agent.application.AgentErrorCodes;
import com.travelagent.travelplanner.agent.application.AgentRunCompletion;
import com.travelagent.travelplanner.agent.application.AgentRunCompletionService;
import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;

import io.swagger.v3.oas.annotations.Hidden;

import jakarta.validation.constraints.NotBlank;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 完稿回调：agent-service 收尾后主动通知 Java 落库。
 *
 * <p>这是唯一能保证"用户关掉页面也有结果"的通道，SSE 断了不算失败。
 * 按 {@code run_id} 幂等：重复请求只记日志、不重复落库。</p>
 *
 * <p>用 {@code @Hidden} 从 OpenAPI 里排除：这是服务间接口，不该出现在前端能读到的契约里。</p>
 */
@RestController
@RequestMapping("/internal/v1/agent/runs")
@Validated
@Hidden
public class InternalAgentCallbackController {

    private final AgentRunCompletionService completionService;

    /**
     * 构造控制器。
     *
     * @param completionService 回调处理服务
     */
    public InternalAgentCallbackController(AgentRunCompletionService completionService) {
        this.completionService = completionService;
    }

    /**
     * 接收 run 完稿回调。
     *
     * @param runId 路径里的 run 标识，必须与请求体一致，防止串写
     * @param request 回调载荷
     * @return 统一响应，data 为是否首次处理
     */
    @PostMapping("/{runId}/complete")
    public ApiResponse<CallbackResult> complete(
            @PathVariable @NotBlank String runId,
            @RequestBody CompleteRunRequest request) {
        if (request.runId() != null && !request.runId().equals(runId)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "runId 与请求体不一致");
        }
        boolean firstTime = completionService.complete(new AgentRunCompletion(
                runId, request.tripId(), request.status(), request.itinerary(), request.error(),
                AgentErrorCodes.toBusinessCode(request.errorCode())));
        return ApiResponse.ok(new CallbackResult(firstTime));
    }

    /**
     * 回调载荷，字段名与 agent-service 的请求体保持一致。
     *
     * @param runId run 标识
     * @param tripId 行程标识，可为空
     * @param status 终态
     * @param itinerary 成稿行程
     * @param error 失败原因
     * @param errorCode 失败业务码
     */
    record CompleteRunRequest(
            @JsonProperty("run_id") String runId,
            @JsonProperty("trip_id") String tripId,
            @JsonProperty("status") @NotBlank String status,
            @JsonProperty("itinerary") JsonNode itinerary,
            @JsonProperty("error") String error,
            @JsonProperty("error_code") JsonNode errorCode) {
    }

    /**
     * 回调受理结果。
     *
     * @param firstTime 是否首次处理；false 表示重复回调被幂等忽略
     */
    record CallbackResult(boolean firstTime) {
    }
}
