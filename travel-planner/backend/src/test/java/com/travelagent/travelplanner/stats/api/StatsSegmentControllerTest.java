package com.travelagent.travelplanner.stats.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

/** 用户画像分组接口集成测试：真实 SQL 跑在 MySQL 8 上，验证分组口径。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class StatsSegmentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private void insertEvents(long userId, String eventType, LocalDateTime time, int count) {
        for (int index = 0; index < count; index++) {
            jdbcTemplate.update(
                    "INSERT INTO stats_event (event_type, user_id, duration_ms, success, degraded, create_time)"
                            + " VALUES (?, ?, 100, TRUE, FALSE, ?)",
                    eventType, userId, Timestamp.valueOf(time));
        }
    }

    private void seedFourSegments() {
        LocalDateTime now = LocalDateTime.now();
        // 高频活跃：近 7 天，事件数达到 30 次门槛
        insertEvents(9001L, "TRIP_PLANNED", now.minusHours(1), 30);
        // 活跃：近 7 天，但只有 1 次
        insertEvents(9002L, "TRIP_PLANNED", now.minusDays(2), 1);
        // 沉默：10 天前活跃过
        insertEvents(9003L, "TRIP_PLANNED", now.minusDays(10), 2);
        // 流失：40 天前活跃过
        insertEvents(9004L, "TRIP_PLANNED", now.minusDays(40), 3);
    }

    @Test
    @DisplayName("四个分组的用户数按活跃口径落位，没有埋点的用户不进分母")
    void groupsUsersByActivity() throws Exception {
        String bearer = adminBearer();
        // 登录本身会写一条带 user_id 的埋点，先清掉，让分母只由种子数据决定
        jdbcTemplate.update("DELETE FROM stats_event");
        seedFourSegments();

        mockMvc.perform(get("/api/v1/admin/stats/segments")
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.windowDays").value(90))
                .andExpect(jsonPath("$.data.segments.length()").value(4))
                .andExpect(jsonPath("$.data.segments[0].segment").value("HEAVY_ACTIVE"))
                .andExpect(jsonPath("$.data.segments[0].userCount").value(1))
                .andExpect(jsonPath("$.data.segments[0].eventCount").value(30))
                .andExpect(jsonPath("$.data.segments[1].segment").value("ACTIVE"))
                .andExpect(jsonPath("$.data.segments[1].userCount").value(1))
                .andExpect(jsonPath("$.data.segments[2].segment").value("SILENT"))
                .andExpect(jsonPath("$.data.segments[2].userCount").value(1))
                .andExpect(jsonPath("$.data.segments[3].segment").value("CHURNED"))
                .andExpect(jsonPath("$.data.segments[3].userCount").value(1))
                .andExpect(jsonPath("$.data.totalUsers").value(4));
    }

    @Test
    @DisplayName("没有埋点时分组照样返回四档，人数为 0")
    void returnsEmptySegmentsWithoutEvents() throws Exception {
        String bearer = adminBearer();
        jdbcTemplate.update("DELETE FROM stats_event");

        mockMvc.perform(get("/api/v1/admin/stats/segments")
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalUsers").value(0))
                .andExpect(jsonPath("$.data.segments.length()").value(4))
                .andExpect(jsonPath("$.data.segments[0].share").value(0.0));
    }

    @Test
    @DisplayName("普通用户拿不到画像分组")
    void standardUserCannotReadSegments() throws Exception {
        mockMvc.perform(get("/api/v1/admin/stats/segments")
                        .header(HttpHeaders.AUTHORIZATION, loginBearer("demo", "Demo123456")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.code()));
    }

    private String adminBearer() throws Exception {
        return loginBearer("admin", "Admin123456");
    }

    private String loginBearer(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "loginType", "PASSWORD",
                                "username", username,
                                "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        String token = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data")
                .path("accessToken")
                .asText();
        return "Bearer " + token;
    }
}
