package com.travelagent.travelplanner.agent.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.config.AgentServiceProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/** 智能体客户端出站地址（SSRF）校验接线测试。 */
@DisplayName("智能体客户端出站地址校验")
class AgentServiceClientConfigTest {

    private final AgentServiceClientConfig config = new AgentServiceClientConfig();

    @Test
    @DisplayName("未放行回环时拒绝 127.0.0.1 的智能体地址")
    void rejectsLoopbackBaseUrlWhenLoopbackDisallowed() {
        AgentServiceProperties properties =
                new AgentServiceProperties("http://127.0.0.1:18100", "token", 2000, 12000);

        assertThatThrownBy(() -> config.agentServiceRestClient(properties, false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("出站地址");
    }

    @Test
    @DisplayName("本地环境放行回环的智能体地址")
    void allowsLoopbackBaseUrlWhenConfigured() {
        AgentServiceProperties properties =
                new AgentServiceProperties("http://127.0.0.1:18100", "token", 2000, 12000);

        RestClient client = config.agentServiceRestClient(properties, true);

        assertThat(client).isNotNull();
    }
}
