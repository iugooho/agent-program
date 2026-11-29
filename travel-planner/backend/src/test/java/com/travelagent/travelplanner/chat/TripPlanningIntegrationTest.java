package com.travelagent.travelplanner.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.auth.domain.UserRepository;
import com.travelagent.travelplanner.chat.application.PlanningProgressSource;
import com.travelagent.travelplanner.chat.domain.TripRequestRepository;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** 规划入口的端到端测试：发起规划、继续对话、进度快照与进度流。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@TestPropertySource(properties = "app.chat.stream-timeout=2s")
class TripPlanningIntegrationTest {

    private static final String PASSWORD = "Trip123456";
    private static final String MESSAGE = "从成都去云南 5 天，2 个人，预算 8000，休闲一点，不要购物";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TripRequestRepository tripRequestRepository;

    @Autowired
    private PlanningProgressSource progressSource;

    @Test
    @DisplayName("一句话发起规划会建会话、返回 tripId 并给出第一帧进度")
    void startTripCreatesConversationAndProgress() throws Exception {
        String token = registerAndLogin();

        MvcResult created = mockMvc.perform(post("/api/v1/trips")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("message", MESSAGE))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tripId").isNumber())
                .andExpect(jsonPath("$.data.conversationId").isNumber())
                .andExpect(jsonPath("$.data.progress.stage").value("REQUEST_PARSING"))
                .andExpect(jsonPath("$.data.progress.status").value("RUNNING"))
                .andExpect(jsonPath("$.data.progress.stages.length()").value(7))
                .andReturn();
        long tripId = objectMapper.readTree(created.getResponse().getContentAsString())
                .path("data").path("tripId").asLong();
        long conversationId = objectMapper.readTree(created.getResponse().getContentAsString())
                .path("data").path("conversationId").asLong();

        mockMvc.perform(get("/api/v1/conversations")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(conversationId));

        assertThat(progressSource.progress(tripId)).isPresent();
    }

    @Test
    @DisplayName("在规划会话里继续对话会落到同一个会话的消息表")
    void tripMessageAppendsToConversation() throws Exception {
        String token = registerAndLogin();
        long[] ids = createTrip(token);

        mockMvc.perform(post("/api/v1/trips/{tripId}/messages", ids[0])
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("content", "把酒店换成民宿"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userMessage.content").value("把酒店换成民宿"))
                .andExpect(jsonPath("$.data.reply.status").value("PENDING"));

        mockMvc.perform(get("/api/v1/conversations/{conversationId}/messages", ids[1])
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].content").value("把酒店换成民宿"));
    }

    @Test
    @DisplayName("需求解析完成后进度推进到交通阶段，其余阶段仍是等待")
    void progressAdvancesAfterParsing() throws Exception {
        String token = registerAndLogin();
        long[] ids = createTrip(token);

        assertThat(tripRequestRepository.markParsed(ids[0], LocalDateTime.now())).isTrue();

        var progress = progressSource.progress(ids[0]).orElseThrow();
        assertThat(progress.currentStage().name()).isEqualTo("TRANSPORT");
        assertThat(progress.status().name()).isEqualTo("WAITING");
        assertThat(progress.percent()).isEqualTo(14);
        assertThat(progress.stages().getFirst().status().name()).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("规划进度流返回 SSE，且别人的规划按不存在处理")
    void streamRequiresOwnership() throws Exception {
        String owner = registerAndLogin();
        long[] ids = createTrip(owner);

        mockMvc.perform(get("/api/v1/trips/{tripId}/stream", ids[0])
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted());

        String stranger = registerAndLogin();
        mockMvc.perform(get("/api/v1/trips/{tripId}/stream", ids[0])
                        .header(HttpHeaders.AUTHORIZATION, bearer(stranger))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isNotFound());
    }

    private long[] createTrip(String token) throws Exception {
        MvcResult created = mockMvc.perform(post("/api/v1/trips")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("message", MESSAGE))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = objectMapper.readTree(created.getResponse().getContentAsString()).path("data");
        return new long[] {data.path("tripId").asLong(), data.path("conversationId").asLong()};
    }

    private String registerAndLogin() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String username = "trip_" + suffix;
        String email = username + "@example.com";
        userRepository.createUser(username, email, passwordEncoder.encode(PASSWORD), "trip tester");

        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "loginType", "PASSWORD",
                                "username", username,
                                "password", PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(login.getResponse().getContentAsString())
                .path("data").path("accessToken").asText();
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }
}
