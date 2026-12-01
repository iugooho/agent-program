package com.travelagent.travelplanner.agent.api.internal;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import com.travelagent.travelplanner.agent.application.AgentTraceService;
import com.travelagent.travelplanner.agent.application.AgentTraceService.AgentTraceView;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.travelagent.travelplanner.support.WebMvcSecurityTestSupport;
/**
 * 轨迹回放接口：按 run 返回一串按写入顺序排列的记录。
 */
@WebMvcTest(InternalAgentTraceController.class)
@AutoConfigureMockMvc(addFilters = false)
class InternalAgentTraceControllerTest extends WebMvcSecurityTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AgentTraceService agentTraceService;

    @Test
    @DisplayName("返回轨迹列表与关键字段")
    void returnsTraceList() throws Exception {
        when(agentTraceService.listByRun(eq("run-1"))).thenReturn(List.of(
                new AgentTraceView(1L, "trip-1", "run-1", "agent", "intake", 1, "ok", 12,
                        "abc123", "{\"intent\":\"plan\"}", "", LocalDateTime.now()),
                new AgentTraceView(2L, "trip-1", "run-1", "agent", "critic", 2, "degraded", 30,
                        "def456", "{\"score\":58}", "天气源超时", LocalDateTime.now())));

        mockMvc.perform(get("/internal/v1/agent/runs/run-1/traces"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value(1))
                .andExpect(jsonPath("$.data[0].agentName").value("intake"))
                .andExpect(jsonPath("$.data[0].outputText").value("{\"intent\":\"plan\"}"))
                .andExpect(jsonPath("$.data[1].status").value("degraded"))
                .andExpect(jsonPath("$.data[1].errorMsg").value("天气源超时"));
    }

    @Test
    @DisplayName("run 没有轨迹时返回空数组，不是 404")
    void emptyRunReturnsEmptyList() throws Exception {
        when(agentTraceService.listByRun(eq("run-none"))).thenReturn(List.of());

        mockMvc.perform(get("/internal/v1/agent/runs/run-none/traces"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }
}
