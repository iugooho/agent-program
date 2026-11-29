package com.travelagent.travelplanner.agent.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 生成行程的请求体：用户这一轮的自然语言需求。
 *
 * <p>刻意只有一个自由文本字段：结构化字段（目的地、天数、预算……）由智能体的 requirement
 * Agent 负责抽取，Java 侧不做二次解析，避免两边规则不一致。</p>
 */
public record GenerateTripRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "用户自然语言需求",
                example = "从成都去西安玩4天，两个人，预算5000，想看兵马俑")
        @NotBlank(message = "不能为空")
        @Size(max = 2000, message = "长度不能超过 2000")
        String query,

        @Schema(description = "会话 ID，作为 LangGraph 的 thread_id；不传则由后端按 tripId 生成",
                example = "c_20261127_001")
        @Size(max = 64, message = "长度不能超过 64")
        String conversationId) {
}
