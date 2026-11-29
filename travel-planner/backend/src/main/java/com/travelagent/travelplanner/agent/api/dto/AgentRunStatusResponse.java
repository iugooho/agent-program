package com.travelagent.travelplanner.agent.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * run 状态查询结果。
 *
 * @param runId run 唯一标识
 * @param tripId 行程 ID
 * @param status 状态：running / completed / failed / cancelled / timeout
 * @param errorCode 失败时的 22xx 业务码，成功或运行中为 0
 * @param message 失败原因，成功时为空串
 */
@Schema(description = "run 状态")
public record AgentRunStatusResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String runId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tripId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "running") String status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "0") int errorCode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String message) {
}
