package com.travelagent.travelplanner.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.auth.domain.UserRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** 用户画像端到端测试：埋点上报、实时特征与画像查询。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ProfileIntegrationTest {

    private static final String PASSWORD = "Profile123456";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("上报点击、点赞与停留后，画像立刻反映兴趣标签与行为分布")
    void ingestBuildsProfileInRealTime() throws Exception {
        String token = registerAndLogin();
        String payload = payload(List.of(
                event("CLICK", "ATTRACTION", "1024", "西湖", null),
                event("LIKE", "ATTRACTION", "1024", "西湖", null),
                event("DWELL", "ATTRACTION", "1024", "西湖", 300_000)));

        mockMvc.perform(post("/api/v1/events")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accepted").value(3));

        mockMvc.perform(get("/api/v1/users/me/profile")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalEvents").value(3))
                .andExpect(jsonPath("$.data.tags[0].name").value("西湖"))
                .andExpect(jsonPath("$.data.tags[0].percent").value(100))
                .andExpect(jsonPath("$.data.behaviors.length()").value(3));

        mockMvc.perform(get("/api/v1/users/me/events").param("limit", "10")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].type").value("DWELL"))
                .andExpect(jsonPath("$.data[0].dwellMs").value(300_000));
    }

    @Test
    @DisplayName("画像得分随行为类型区分：收藏权重高于点击")
    void favoriteOutweighsClick() throws Exception {
        String token = registerAndLogin();
        String payload = payload(List.of(
                event("CLICK", "HOTEL", "h-1", "亚朵酒店", null),
                event("FAVORITE", "ATTRACTION", "1024", "西湖", null)));

        mockMvc.perform(post("/api/v1/events")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk());

        MvcResult result = mockMvc.perform(get("/api/v1/users/me/profile")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk())
                .andReturn();
        var tags = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("tags");
        assertThat(tags.get(0).path("name").asText()).isEqualTo("西湖");
        assertThat(tags.get(0).path("score").asDouble())
                .isGreaterThan(tags.get(1).path("score").asDouble());
    }

    @Test
    @DisplayName("导出行为通过数据库约束并写入大屏导出事件")
    void exportEventIsAcceptedAndRecorded() throws Exception {
        String token = registerAndLogin();
        Integer before = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM stats_event WHERE event_type = 'EXPORT_COMPLETED'",
                Integer.class);
        String payload = payload(List.of(event("EXPORT", "ITINERARY", "PDF", "PDF", null)));

        mockMvc.perform(post("/api/v1/events")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accepted").value(1));

        Integer after = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM stats_event WHERE event_type = 'EXPORT_COMPLETED'",
                Integer.class);
        assertThat(after).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("非法事件返回参数错误，未登录访问画像返回 401")
    void rejectsInvalidRequests() throws Exception {
        String token = registerAndLogin();
        String payload = payload(List.of(event("UNKNOWN", "ATTRACTION", "1024", "西湖", null)));

        mockMvc.perform(post("/api/v1/events")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/users/me/profile"))
                .andExpect(status().isUnauthorized());
    }

    private String payload(List<Map<String, Object>> events) throws Exception {
        return objectMapper.writeValueAsString(Map.of("events", events));
    }

    private Map<String, Object> event(
            String type, String targetType, String targetId, String name, Integer dwellMs) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", type);
        event.put("targetType", targetType);
        event.put("targetId", targetId);
        event.put("targetName", name);
        if (dwellMs != null) {
            event.put("dwellMs", dwellMs);
        }
        return event;
    }

    private String registerAndLogin() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String username = "profile_" + suffix;
        String email = username + "@example.com";
        userRepository.createUser(username, email, passwordEncoder.encode(PASSWORD), "profile tester");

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
