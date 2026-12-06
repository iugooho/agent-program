package com.travelagent.travelplanner.agent.infrastructure.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.agent.application.tool.ToolInvocation;
import com.travelagent.travelplanner.itinerary.infrastructure.tool.AmapClient;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AmapProxyToolProviderTest {

    @Mock
    private AmapClient amapClient;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void proxiesAmapResponseThroughJavaToolBridge() throws Exception {
        String args = """
                {
                  "path": "/v3/place/text",
                  "params": {"keywords": "兵马俑", "city": "西安"}
                }
                """;
        when(amapClient.proxy(eq("/v3/place/text"), eq(Map.of(
                "keywords", "兵马俑",
                "city", "西安"))))
                .thenReturn(objectMapper.readTree("{\"status\":\"1\",\"pois\":[]}"));
        AmapProxyToolProvider provider = new AmapProxyToolProvider(amapClient, objectMapper);

        Map<String, Object> result = provider.invoke(
                new ToolInvocation("run-1", "trip-1", objectMapper.readTree(args)));

        assertThat(result).containsEntry("status", "1");
        verify(amapClient).proxy("/v3/place/text", Map.of(
                "keywords", "兵马俑",
                "city", "西安"));
    }
}
