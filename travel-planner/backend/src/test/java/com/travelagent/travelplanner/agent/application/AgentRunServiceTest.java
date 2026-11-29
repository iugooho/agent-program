package com.travelagent.travelplanner.agent.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import com.travelagent.travelplanner.agent.api.dto.AgentRunAcceptedResponse;
import com.travelagent.travelplanner.agent.api.dto.GenerateTripRequest;
import com.travelagent.travelplanner.agent.api.dto.ResumeAgentRunRequest;
import com.travelagent.travelplanner.agent.infrastructure.AgentGatewayClient;
import com.travelagent.travelplanner.agent.infrastructure.AgentRunSnapshot;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 应用服务只负责编排语义，最要紧的一条是 thread_id 的取法。
 *
 * <p>LangGraph 的 checkpoint 按 thread_id 存，同一行程每次都换 thread_id，
 * 等于每次重新解析需求、丢掉上一轮的追问上下文。</p>
 */
@ExtendWith(MockitoExtension.class)
class AgentRunServiceTest {

    @Mock
    private AgentGatewayClient gatewayClient;

    @InjectMocks
    private AgentRunService agentRunService;

    @Test
    @DisplayName("没传 conversationId 时 thread_id 用 trip:<tripId>")
    void fallsBackToTripScopedThreadId() {
        when(gatewayClient.startRun(eq("trip-1"), eq("trip:trip-1"), eq("去西安"), eq("")))
                .thenReturn(new AgentRunSnapshot("run-1", "trip-1", "running", 0, ""));

        AgentRunAcceptedResponse accepted = agentRunService.start(
                "trip-1", new GenerateTripRequest("去西安", null), "");

        assertThat(accepted.runId()).isEqualTo("run-1");
        assertThat(accepted.tripId()).isEqualTo("trip-1");
        verify(gatewayClient).startRun("trip-1", "trip:trip-1", "去西安", "");
    }

    @Test
    @DisplayName("传了 conversationId 就直接作为 thread_id")
    void usesConversationIdAsThreadId() {
        when(gatewayClient.startRun(eq("trip-1"), eq("c-9"), eq("去西安"), eq("u-1")))
                .thenReturn(new AgentRunSnapshot("run-2", "trip-1", "running", 0, ""));

        agentRunService.start("trip-1", new GenerateTripRequest("去西安", "c-9"), "u-1");

        verify(gatewayClient).startRun("trip-1", "c-9", "去西安", "u-1");
    }

    @Test
    @DisplayName("resume 把 answers 转成 field/value 的 Map 列表")
    void resumeMapsAnswers() {
        when(gatewayClient.resumeRun(eq("run-1"), anyList()))
                .thenReturn(new AgentRunSnapshot("run-1", "trip-1", "running", 0, ""));

        agentRunService.resume("run-1", new ResumeAgentRunRequest(
                List.of(new ResumeAgentRunRequest.Answer("days", "4"))));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Map<String, String>>> captor = ArgumentCaptor.forClass(List.class);
        verify(gatewayClient).resumeRun(eq("run-1"), captor.capture());
        assertThat(captor.getValue()).hasSize(1);
        assertThat(captor.getValue().get(0)).containsEntry("field", "days").containsEntry("value", "4");
    }
}
