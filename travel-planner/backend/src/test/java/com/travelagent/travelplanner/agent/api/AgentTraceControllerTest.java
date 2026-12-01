package com.travelagent.travelplanner.agent.api;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import com.travelagent.travelplanner.agent.application.AgentTraceService;
import com.travelagent.travelplanner.agent.application.AgentTraceService.AgentReplayView;
import com.travelagent.travelplanner.agent.application.AgentTraceService.AgentTraceView;
import com.travelagent.travelplanner.support.WebMvcSecurityTestSupport;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 调试台对外接口：按行程查轨迹、按 traceId 回放。
 */
@WebMvcTest(AgentTraceController.class)
@AutoConfigureMockMvc(addFilters = false)
class AgentTraceControllerTest extends WebMvcSecurityTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AgentTraceService agentTraceService;

    @Test
    @DisplayName("按行程返回轨迹列表")
    void returnsTracesOfTrip() throws Exception {
        when(agentTraceService.listByTrip(eq("trip-1"))).thenReturn(List.of(
                new AgentTraceView(1L, "trip-1", "run-1", "agent", "intake", 1, "ok", 12,
                        "abc123", "{\"intent\":\"plan\"}", "", LocalDateTime.now()),
                new AgentTraceView(2L, "trip-1", "run-1", "agent", "critic", 1, "degraded", 30,
                        "def456", "{\"score\":58}", "质检超时", LocalDateTime.now())));

        mockMvc.perform(get("/api/v1/agent/trips/trip-1/traces"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value(1))
                .andExpect(jsonPath("$.data[0].agentName").value("intake"))
                .andExpect(jsonPath("$.data[1].status").value("degraded"))
                .andExpect(jsonPath("$.data[1].errorMsg").value("质检超时"));
    }

    @Test
    @DisplayName("行程没有轨迹时返回空数组")
    void emptyTripReturnsEmptyList() throws Exception {
        when(agentTraceService.listByTrip(eq("trip-none"))).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/agent/trips/trip-none/traces"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    @DisplayName("回放返回目标轨迹与同 run 时间线")
    void replayReturnsTimeline() throws Exception {
        AgentTraceView target = new AgentTraceView(7L, "trip-1", "run-1", "agent", "planner", 1, "ok", 40,
                "aaa111", "{\"draft\":true}", "", LocalDateTime.now());
        AgentTraceView sibling = new AgentTraceView(6L, "trip-1", "run-1", "agent", "intake", 1, "ok", 12,
                "bbb222", "{}", "", LocalDateTime.now());
        when(agentTraceService.replay(eq(7L)))
                .thenReturn(new AgentReplayView(target, List.of(sibling, target), "trip-1", "run-1"));

        mockMvc.perform(get("/api/v1/agent/replay/7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.trace.id").value(7))
                .andExpect(jsonPath("$.data.trace.agentName").value("planner"))
                .andExpect(jsonPath("$.data.timeline.length()").value(2))
                .andExpect(jsonPath("$.data.runId").value("run-1"));
    }

    @Test
    @DisplayName("traceId 必须是正数")
    void rejectsNonPositiveTraceId() throws Exception {
        mockMvc.perform(get("/api/v1/agent/replay/0"))
                .andExpect(status().isBadRequest());
    }
}
