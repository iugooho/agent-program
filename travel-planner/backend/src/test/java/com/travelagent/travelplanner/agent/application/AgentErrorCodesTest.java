package com.travelagent.travelplanner.agent.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.common.error.ErrorCode;

import org.junit.jupiter.api.Test;

/**
 * {@link AgentErrorCodes} 的换算规则测试。
 *
 * <p>覆盖 agent-service 实际会给出的四种形状：空串、字符串标签、整数、null。</p>
 */
class AgentErrorCodesTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void emptyStringBecomesZero() throws Exception {
        assertThat(AgentErrorCodes.toBusinessCode(objectMapper.readTree("\"\""))).isZero();
    }

    @Test
    void nullBecomesZero() throws Exception {
        assertThat(AgentErrorCodes.toBusinessCode(null)).isZero();
        assertThat(AgentErrorCodes.toBusinessCode(objectMapper.readTree("null"))).isZero();
    }

    @Test
    void stringLabelBecomesGenerationFailed() throws Exception {
        assertThat(AgentErrorCodes.toBusinessCode(objectMapper.readTree("\"node_error\"")))
                .isEqualTo(ErrorCode.ITINERARY_GENERATION_FAILED.code());
        assertThat(AgentErrorCodes.toBusinessCode(objectMapper.readTree("\"adapter_error\"")))
                .isEqualTo(ErrorCode.ITINERARY_GENERATION_FAILED.code());
    }

    @Test
    void numberAndNumericStringAreUsedAsIs() throws Exception {
        assertThat(AgentErrorCodes.toBusinessCode(objectMapper.readTree("2201"))).isEqualTo(2201);
        assertThat(AgentErrorCodes.toBusinessCode(objectMapper.readTree("\"2201\""))).isEqualTo(2201);
    }
}
