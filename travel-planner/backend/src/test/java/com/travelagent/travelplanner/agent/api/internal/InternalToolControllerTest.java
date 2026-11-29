package com.travelagent.travelplanner.agent.api.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.travelagent.travelplanner.agent.application.tool.ToolInvocation;
import com.travelagent.travelplanner.agent.application.tool.ToolProvider;
import com.travelagent.travelplanner.agent.application.tool.ToolProviderRegistry;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 内部工具接口：注册过的工具能出数，没注册的回 1002，不能靠假数据糊过去。
 */
@WebMvcTest(InternalToolController.class)
@AutoConfigureMockMvc(addFilters = false)
class InternalToolControllerTest {

    private static final String CALL_BODY =
            "{\"run_id\":\"run-1\",\"trip_id\":\"trip-1\",\"args\":{\"destination\":\"西安\"}}";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ToolProviderRegistry registry;

    @Test
    @DisplayName("已注册的工具返回 data")
    void registeredToolReturnsData() throws Exception {
        ToolProvider provider = new ToolProvider() {
            @Override
            public String toolName() {
                return "attractions";
            }

            @Override
            public Map<String, Object> invoke(ToolInvocation invocation) {
                return Map.of("items", List.of(Map.of("name", "兵马俑")));
            }
        };
        when(registry.find("attractions")).thenReturn(Optional.of(provider));

        mockMvc.perform(post("/internal/v1/tools/attractions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CALL_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.items[0].name").value("兵马俑"));
    }

    @Test
    @DisplayName("未注册的工具返回 1002，让智能体按降级处理")
    void unimplementedToolReturnsNotFound() throws Exception {
        when(registry.find(any())).thenReturn(Optional.empty());

        mockMvc.perform(post("/internal/v1/tools/weather")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CALL_BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(1002));
    }

    @Test
    @DisplayName("校验端点未就绪时同样 1002，而不是假装通过")
    void validateEndpointReportsNotReady() throws Exception {
        when(registry.find("validate-itinerary")).thenReturn(Optional.empty());

        mockMvc.perform(post("/internal/v1/itinerary/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CALL_BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(1002));
    }
}
