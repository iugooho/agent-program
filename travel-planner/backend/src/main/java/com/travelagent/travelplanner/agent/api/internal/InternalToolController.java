package com.travelagent.travelplanner.agent.api.internal;

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.travelagent.travelplanner.agent.application.tool.ToolInvocation;
import com.travelagent.travelplanner.agent.application.tool.ToolProvider;
import com.travelagent.travelplanner.agent.application.tool.ToolProviderRegistry;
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
 * 内部工具接口：智能体的五个取数 Agent 通过这里取数据，而不是直连第三方。
 *
 * <p>为什么绕这一道：第三方 Key、限流熔断、{@code tool_calls} 溯源、结果缓存都集中在 Java，
 * 多一个直连点就多一份密钥落点和一套限流逻辑。工具实现按名字注册（{@link ToolProvider}），
 * Python 侧只认名字，换数据源不用改 Agent。</p>
 *
 * <p>当前仓库还没有工具实现，所以每次调用都会拿到 1002「工具未实现」。智能体侧会把这个环节
 * 标成 degraded 继续出稿，而不是拿假数据糊过去——这是刻意保留的诚实降级。</p>
 */
@RestController
@RequestMapping("/internal/v1")
@Validated
@Hidden
public class InternalToolController {

    private final ToolProviderRegistry registry;

    /**
     * 构造控制器。
     *
     * @param registry 工具注册表
     */
    public InternalToolController(ToolProviderRegistry registry) {
        this.registry = registry;
    }

    /**
     * 通用工具入口：{@code POST /internal/v1/tools/{tool}}。
     *
     * @param tool 工具名，例如 attractions
     * @param request 调用上下文
     * @return 工具结果，包在 data 里
     */
    @PostMapping("/tools/{tool}")
    public ApiResponse<Map<String, Object>> callTool(
            @PathVariable @NotBlank String tool,
            @RequestBody ToolCallRequest request) {
        ToolProvider provider = registry.find(tool)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "工具未实现: " + tool));
        return ApiResponse.ok(invoke(provider, tool, request));
    }

    /**
     * 行程校验入口：与 E 约定的独立路径，语义上不属于"取数工具"。
     *
     * <p>实现仍走同一张注册表（工具名 {@code validate-itinerary}），避免两套扩展点。</p>
     *
     * @param request 校验上下文，{@code args} 里带 itinerary 与 request
     * @return 校验结果
     */
    @PostMapping("/itinerary/validate")
    public ApiResponse<Map<String, Object>> validateItinerary(@RequestBody ToolCallRequest request) {
        ToolProvider provider = registry.find("validate-itinerary")
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "校验实现未就绪（归 E）"));
        return ApiResponse.ok(invoke(provider, "validate-itinerary", request));
    }

    /**
     * 执行工具并保证返回非空结构。
     *
     * @param provider 工具实现
     * @param tool 工具名，用于报错定位
     * @param request 调用上下文
     * @return 结构化结果，实现返回 null 时给空 Map
     */
    private Map<String, Object> invoke(ToolProvider provider, String tool, ToolCallRequest request) {
        Map<String, Object> result = provider.invoke(
                new ToolInvocation(request.runId(), request.tripId(), request.args()));
        if (result == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "工具返回空结果: " + tool);
        }
        return new LinkedHashMap<>(result);
    }

    /**
     * 工具调用上下文，字段名与 agent-service 的请求体一致。
     *
     * @param runId run 标识
     * @param tripId 行程 ID
     * @param args 工具参数
     */
    record ToolCallRequest(
            @JsonProperty("run_id") String runId,
            @JsonProperty("trip_id") String tripId,
            @JsonProperty("args") JsonNode args) {
    }
}
