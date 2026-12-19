package com.travelagent.travelplanner.agent.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelagent.travelplanner.agent.application.AgentRunCompletion;
import com.travelagent.travelplanner.agent.application.AgentRunCompletionHandler;
import com.travelagent.travelplanner.agent.application.AgentRunCompletionService;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.travelagent.travelplanner.support.WebMvcSecurityTestSupport;
/**
 * 完稿回调：同一 run 重复回调必须只落库一次，runId 与路径不一致要挡住。
 */
@WebMvcTest(InternalAgentCallbackController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(AgentRunCompletionService.class)
class InternalAgentCallbackControllerTest extends WebMvcSecurityTestSupport {

    private static final String BODY =
            "{\"run_id\":\"run-1\",\"trip_id\":\"trip-1\",\"status\":\"completed\","
                    + "\"itinerary\":{\"days\":[{\"day\":1}]},\"error\":null,\"error_code\":0}";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AgentRunCompletionHandler handler;

    @Test
    @DisplayName("首次回调返回 firstTime=true 并交给落库实现")
    void firstCompletionIsAccepted() throws Exception {
        mockMvc.perform(post("/internal/v1/agent/runs/run-1/complete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.firstTime").value(true));

        verify(handler).handle(any());
    }

    @Test
    @DisplayName("重复回调返回 firstTime=false，不重复落库")
    void duplicateCompletionIsIdempotent() throws Exception {
        clearInvocations(handler);
        String duplicate = BODY.replace("run-1", "run-2");
        mockMvc.perform(post("/internal/v1/agent/runs/run-2/complete")
                .contentType(MediaType.APPLICATION_JSON)
                .content(duplicate));
        mockMvc.perform(post("/internal/v1/agent/runs/run-2/complete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(duplicate))
                .andExpect(jsonPath("$.data.firstTime").value(false));

        verify(handler, times(1)).handle(any());
    }

    @Test
    @DisplayName("trip_id 透传给落库实现，缺省时由落库方按 run 反查")
    void passesTripIdThrough() throws Exception {
        clearInvocations(handler);
        mockMvc.perform(post("/internal/v1/agent/runs/run-4/complete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.replace("run-1", "run-4")))
                .andExpect(status().isOk());

        ArgumentCaptor<AgentRunCompletion> captor = ArgumentCaptor.forClass(AgentRunCompletion.class);
        verify(handler).handle(captor.capture());
        assertThat(captor.getValue().tripId()).isEqualTo("trip-1");
        assertThat(captor.getValue().runId()).isEqualTo("run-4");
    }

    @Test
    @DisplayName("路径 runId 与请求体不一致时返回 1000，防止串写别的 run")
    void rejectsMismatchedRunId() throws Exception {
        mockMvc.perform(post("/internal/v1/agent/runs/run-3/complete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1000));
    }
}
