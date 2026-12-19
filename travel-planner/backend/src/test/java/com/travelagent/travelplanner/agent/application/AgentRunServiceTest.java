package com.travelagent.travelplanner.agent.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.agent.api.dto.AgentItineraryResponse;
import com.travelagent.travelplanner.agent.api.dto.AgentRunAcceptedResponse;
import com.travelagent.travelplanner.agent.api.dto.GenerateTripRequest;
import com.travelagent.travelplanner.agent.api.dto.ResumeAgentRunRequest;
import com.travelagent.travelplanner.agent.infrastructure.AgentGatewayClient;
import com.travelagent.travelplanner.agent.infrastructure.AgentRunSnapshot;
import com.travelagent.travelplanner.agent.infrastructure.persistence.PlanningSessionMapper;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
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

    @Mock
    private PlanningSessionMapper planningSessionMapper;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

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

    @Test
    @DisplayName("agent 的 run 台账丢了，就把库里落库的成稿还给前端")
    void fallsBackToStoredItineraryWhenRunMissing() {
        when(gatewayClient.getItinerary("run-old"))
                .thenThrow(new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "run 不存在或已结束"));
        when(planningSessionMapper.findLatestItineraryJson(2L, "trip-1"))
                .thenReturn("{\"title\":\"荆门 3 天 2 晚\",\"days\":[]}");

        AgentItineraryResponse response = agentRunService.itinerary("trip-1", "run-old", 2L);

        // status 给 completed：链路已经结束才会落库，前端据此判断可渲染
        assertThat(response.status()).isEqualTo("completed");
        assertThat(response.itinerary().get("title").asText()).isEqualTo("荆门 3 天 2 晚");
        assertThat(response.error()).isEmpty();
    }

    @Test
    @DisplayName("agent 说这个 run 没有成稿，也回查库里的版本")
    void fallsBackWhenAgentReportsNoItinerary() {
        when(gatewayClient.getItinerary("run-1")).thenReturn(
                new AgentGatewayClient.ItineraryPayload("run-1", "no_itinerary", null, "", null));
        when(planningSessionMapper.findLatestItineraryJson(2L, "trip-1"))
                .thenReturn("{\"title\":\"西安 4 日\"}");

        AgentItineraryResponse response = agentRunService.itinerary("trip-1", "run-1", 2L);

        assertThat(response.itinerary().get("title").asText()).isEqualTo("西安 4 日");
    }

    @Test
    @DisplayName("库里也没有成稿时，run 失效该报 404 就还是报 404")
    void keepsNotFoundWhenNothingStored() {
        when(gatewayClient.getItinerary("run-old"))
                .thenThrow(new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "run 不存在或已结束"));
        when(planningSessionMapper.findLatestItineraryJson(2L, "trip-1")).thenReturn(null);

        assertThatThrownBy(() -> agentRunService.itinerary("trip-1", "run-old", 2L))
                .isInstanceOf(BusinessException.class)
                .extracting(exception -> ((BusinessException) exception).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }
}
