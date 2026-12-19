package com.travelagent.travelplanner.agent.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.travelagent.travelplanner.common.error.ErrorCode;

/**
 * 智能体 {@code error_code} 的兼容换算。
 *
 * <p>agent-service 侧的 {@code error_code} 是字符串标签（{@code node_error} /
 * {@code empty_result} / {@code engine_error} / {@code adapter_error}，成功时为空串），
 * 而对外响应契约里是整数业务码。这里统一做一次容错换算：数字直接采用，数字串解析成整数，
 * 其余非空标签归到 {@link ErrorCode#ITINERARY_GENERATION_FAILED}，空白/null 归 0。</p>
 */
public final class AgentErrorCodes {

    private AgentErrorCodes() {
    }

    /**
     * 把智能体返回的 {@code error_code} 换算成对外业务码。
     *
     * @param raw 原始 JSON 值，可为 null
     * @return 业务码，没有错误时为 0
     */
    public static int toBusinessCode(JsonNode raw) {
        if (raw == null || raw.isNull() || raw.isMissingNode()) {
            return 0;
        }
        if (raw.isNumber()) {
            return raw.asInt();
        }
        String text = raw.asText("").trim();
        if (text.isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException ignored) {
            return ErrorCode.ITINERARY_GENERATION_FAILED.code();
        }
    }
}
