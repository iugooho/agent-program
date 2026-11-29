package com.travelagent.travelplanner.agent.api.dto;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 补参请求：缺参追问后，把用户补充的字段回灌给 run，从断点续跑。
 *
 * <p>answers 允许为空：追问项全是可留空的（出发地/预算）时，用户直接点提交
 * 表示“都按默认来”，由智能体侧补默认值继续跑。
 *
 * @param answers 用户补充的字段值，一次最多 10 个
 */
@Schema(description = "缺参追问的补充答案")
public record ResumeAgentRunRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "补充的字段，最多 10 个；全按默认时可为空")
        @Valid
        @Size(max = 10, message = "一次最多补充 10 个字段")
        List<Answer> answers) {

    /**
     * 单个字段的补充值。
     *
     * @param field 字段名，与 TripRequest 的字段一致，例如 destination、days、people
     * @param value 用户给出的值，统一按字符串传，由智能体做类型收敛
     */
    @Schema(description = "单个字段的补充值")
    public record Answer(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "days") @NotBlank(message = "不能为空")
            String field,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "4") @NotBlank(message = "不能为空")
            String value) {
    }
}
