package com.travelagent.travelplanner.agent.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.travelagent.travelplanner.agent.api.dto.AgentItineraryResponse;
import com.travelagent.travelplanner.agent.api.dto.AgentRunAcceptedResponse;
import com.travelagent.travelplanner.agent.api.dto.GenerateTripRequest;
import com.travelagent.travelplanner.agent.api.dto.ResumeAgentRunRequest;
import com.travelagent.travelplanner.agent.application.AgentRunEventService;
import com.travelagent.travelplanner.agent.application.AgentRunService;
import com.travelagent.travelplanner.agent.application.PlanningSessionService;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.stats.application.StatsEventRecorder;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.travelagent.travelplanner.support.WebMvcSecurityTestSupport;
/**
 * 对外接口的行为：异步受理必须回 202，参数非法必须在进服务之前挡住。
 */
@WebMvcTest(AgentController.class)
@AutoConfigureMockMvc(addFilters = false)
class AgentControllerTest extends WebMvcSecurityTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AgentRunService agentRunService;

    @MockitoBean
    private AgentRunEventService agentRunEventService;

    @MockitoBean
    private PlanningSessionService planningSessionService;

    @MockitoBean
    private StatsEventRecorder statsEventRecorder;

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("generate 返回 202 与 runId，并开始跟踪事件流")
    void generateReturnsAccepted() throws Exception {
        when(agentRunService.start(eq("trip-1"), any(GenerateTripRequest.class), anyString(), anyString()))
                .thenReturn(new AgentRunAcceptedResponse("run-1", "trip-1", "running"));

        mockMvc.perform(post("/api/v1/trips/trip-1/generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"从成都去西安玩4天\",\"conversationId\":\"c-1\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.runId").value("run-1"))
                .andExpect(jsonPath("$.data.tripId").value("trip-1"))
                .andExpect(jsonPath("$.data.status").value("running"));

        verify(agentRunEventService).track("trip-1", "run-1");
        verify(statsEventRecorder).recordConversationCreated(null);
    }

    @Test
    @DisplayName("events 走 SSE，把 lastSeq 透传下去")
    void eventsReturnSseEmitter() throws Exception {
        when(agentRunEventService.subscribe("trip-1", "run-1", 42L)).thenReturn(new SseEmitter());

        // SseEmitter 是异步返回，MockMvc 里只能断言"请求进入了异步阶段"，
        // 内容类型要等容器真正写出首帧才定
        mockMvc.perform(get("/api/v1/trips/trip-1/runs/run-1/events").param("lastSeq", "42")
                        .accept(MediaType.TEXT_EVENT_STREAM).with(authentication()))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted());

        verify(agentRunEventService).subscribe("trip-1", "run-1", 42L);
    }

    @Test
    @DisplayName("query 为空时返回 1000，不触达智能体")
    void rejectsBlankQuery() throws Exception {
        mockMvc.perform(post("/api/v1/trips/trip-1/generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1000));
    }

    @Test
    @DisplayName("resume 把答案原样转给服务层，并返回 202")
    void resumeForwardsAnswers() throws Exception {
        when(agentRunService.resume(eq("run-1"), any(ResumeAgentRunRequest.class)))
                .thenReturn(new AgentRunAcceptedResponse("run-1", "trip-1", "running"));

        mockMvc.perform(post("/api/v1/trips/trip-1/runs/run-1/resume")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[{\"field\":\"days\",\"value\":\"4\"}]}")
                        .with(authentication()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.runId").value("run-1"));

        ArgumentCaptor<ResumeAgentRunRequest> captor = ArgumentCaptor.forClass(ResumeAgentRunRequest.class);
        verify(agentRunService).resume(eq("run-1"), captor.capture());
        List<ResumeAgentRunRequest.Answer> answers = captor.getValue().answers();
        assertThat(answers).hasSize(1);
        assertThat(answers.get(0).field()).isEqualTo("days");
    }

    @Test
    @DisplayName("itinerary 在 run 未完成时返回空 itinerary，前端据此显示生成中")
    void itineraryReturnsNullWhenRunning() throws Exception {
        when(agentRunService.itinerary(eq("trip-1"), eq("run-1"), anyLong()))
                .thenReturn(new AgentItineraryResponse("run-1", "running", null, "", 0));

        mockMvc.perform(get("/api/v1/trips/trip-1/runs/run-1/itinerary").with(authentication()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("running"))
                .andExpect(jsonPath("$.data.itinerary").isEmpty());
    }

    @Test
    @DisplayName("itinerary 完成后原样透出成稿结构，不丢字段")
    void itineraryPassesThroughBody() throws Exception {
        ObjectNode itinerary = JsonNodeFactory.instance.objectNode()
                .put("title", "西安 4 日")
                .put("estimated_total", 4200);
        itinerary.putArray("days").addObject().put("day", 1).put("label", "抵达");
        when(agentRunService.itinerary(eq("trip-1"), eq("run-1"), anyLong()))
                .thenReturn(new AgentItineraryResponse("run-1", "completed", itinerary, "", 0));

        mockMvc.perform(get("/api/v1/trips/trip-1/runs/run-1/itinerary").with(authentication()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("completed"))
                .andExpect(jsonPath("$.data.itinerary.title").value("西安 4 日"))
                .andExpect(jsonPath("$.data.itinerary.days[0].label").value("抵达"));
    }

    @Test
    @DisplayName("run 级接口对不属于当前用户的 tripId 返回 404，不触达智能体")
    void runEndpointRejectsForeignTrip() throws Exception {
        doThrow(new BusinessException(ErrorCode.RESOURCE_NOT_FOUND))
                .when(planningSessionService).requireOwnership(eq(7L), eq("trip-foreign"));

        mockMvc.perform(get("/api/v1/trips/trip-foreign/runs/run-1/itinerary").with(authentication()))
                .andExpect(status().isNotFound());

        verify(agentRunService, org.mockito.Mockito.never())
                .itinerary(eq("trip-foreign"), eq("run-1"), anyLong());
    }

    private RequestPostProcessor authentication() {
        AuthenticatedUser user = new AuthenticatedUser(7, "demo", "USER", "session", List.of("USER"),
                List.of("trip.create", "trip.read", "trip.delete"));
        return request -> {
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(user, null, List.of()));
            return request;
        };
    }
}
