package com.travelagent.travelplanner.chat.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 一句话发起规划的请求体。
 *
 * @param message 自然语言旅行需求
 */
@Schema(description = "一句话发起规划")
public record TripCreateRequest(
        @NotBlank
        @Size(max = 4000)
        @Schema(description = "自然语言旅行需求", example = "从成都去云南 5 天，2 个人，预算 8000，休闲一点，不要购物")
        String message) {
}
