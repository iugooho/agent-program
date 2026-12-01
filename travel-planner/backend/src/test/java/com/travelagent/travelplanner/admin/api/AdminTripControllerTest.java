package com.travelagent.travelplanner.admin.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.util.Map;
import org.hamcrest.Matchers;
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

/** 后台行程浏览接口集成测试：分页、权限与详情。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class AdminTripControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("管理员能分页看到全站行程，列表带报文字符数")
    void adminSeesTripPage() throws Exception {
        long tripId = insertTrip("admin");

        mockMvc.perform(get("/api/v1/admin/trips")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id").value(Matchers.hasItem((int) tripId)))
                .andExpect(jsonPath("$.data.items[0].ownerName").value("admin"))
                .andExpect(jsonPath("$.data.items[0].payloadSize").value(Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.data.total").value(Matchers.greaterThanOrEqualTo(1)));
    }

    @Test
    @DisplayName("按账号关键字过滤行程")
    void filtersByOwnerKeyword() throws Exception {
        insertTrip("admin");

        mockMvc.perform(get("/api/v1/admin/trips")
                        .param("keyword", "nobody-here")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    @DisplayName("详情返回原始请求与行程报文")
    void detailReturnsPayload() throws Exception {
        long tripId = insertTrip("admin");

        mockMvc.perform(get("/api/v1/admin/trips/{tripId}", tripId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value((int) tripId))
                .andExpect(jsonPath("$.data.requestPayload").value(Matchers.containsString("demo")))
                .andExpect(jsonPath("$.data.itineraryPayload").value(Matchers.containsString("days")));
    }

    @Test
    @DisplayName("详情查不到时返回 404")
    void detailOfUnknownTripReturnsNotFound() throws Exception {
        mockMvc.perform(get("/api/v1/admin/trips/{tripId}", 987654321L)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(ErrorCode.RESOURCE_NOT_FOUND.code()));
    }

    @Test
    @DisplayName("普通用户进不了行程浏览接口")
    void standardUserCannotListTrips() throws Exception {
        mockMvc.perform(get("/api/v1/admin/trips")
                        .header(HttpHeaders.AUTHORIZATION, loginBearer("demo", "Demo123456")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.code()));
    }

    private long insertTrip(String ownerUsername) {
        Long ownerId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE username = ?", Long.class, ownerUsername);
        jdbcTemplate.update(
                "INSERT INTO travel_plan (owner_id, request_payload, itinerary_payload, mode) "
                        + "VALUES (?, ?, ?, ?)",
                ownerId,
                "{\"summary\":\"demo request\"}",
                "{\"days\":[{\"day\":1}]}",
                "AGENT");
        return jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM travel_plan WHERE owner_id = ?", Long.class, ownerId);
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
