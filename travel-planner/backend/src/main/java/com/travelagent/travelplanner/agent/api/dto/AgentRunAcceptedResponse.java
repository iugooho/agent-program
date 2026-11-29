package com.travelagent.travelplanner.agent.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 生成行程的受理结果：接口是异步的，先给 runId，进度由事件流推送。
 *
 * @param runId 本次 run 的唯一标识，回调与事件回放都按它对账
 * @param tripId 行程 ID
 * @param status run 状态，受理时固定为 running
 */
@Schema(description = "行程生成受理结果")
public record AgentRunAcceptedResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "run 唯一标识")
        String runId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "行程 ID")
        String tripId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "run 状态", example = "running")
        String status) {
}
