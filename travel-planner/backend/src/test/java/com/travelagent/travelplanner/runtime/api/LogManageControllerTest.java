package com.travelagent.travelplanner.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.common.error.ErrorCode;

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

/**
 * 日志管理接口集成测试：权限、真实 SQL、record 列序映射与参数校验。
 *
 * <p>两个接口是新写的 {@code @Select}，字段靠列序装配，只有真跑一次库才能确认没串位，
 * 所以这里直接往两张表插一行再查回来。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class LogManageControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("普通用户不能读登录日志与错误日志")
    void standardUserIsRejected() throws Exception {
        String bearer = loginBearer("demo", "Demo123456");

        mockMvc.perform(get("/api/v1/admin/login-logs").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.code()));
        mockMvc.perform(get("/api/v1/admin/client-errors").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.code()));
    }

    @Test
    @DisplayName("管理员查登录日志：插入的事件按列序装配回各字段")
    void adminSeesInsertedLoginEvent() throws Exception {
        long userId = adminUserId();
        jdbcTemplate.update("""
                INSERT INTO auth_security_event
                    (user_id, event_type, description, client_ip, user_agent)
                VALUES (?, 'LOGIN_FAILED', '日志管理集成测试', '10.9.9.9', 'JUnit')
                """, userId);

        mockMvc.perform(get("/api/v1/admin/login-logs")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .param("eventType", "login_failed")
                        .param("keyword", "日志管理集成测试"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].username").value("admin"))
                .andExpect(jsonPath("$.data.items[0].eventType").value("LOGIN_FAILED"))
                .andExpect(jsonPath("$.data.items[0].clientIp").value("10.9.9.9"))
                .andExpect(jsonPath("$.data.items[0].userAgent").value("JUnit"))
                .andExpect(jsonPath("$.data.items[0].description").value("日志管理集成测试"));
    }

    @Test
    @DisplayName("管理员查错误日志：堆栈与路由能原样读出")
    void adminSeesInsertedClientError() throws Exception {
        long userId = adminUserId();
        jdbcTemplate.update("""
                INSERT INTO client_errors
                    (user_id, kind, message, source, stack, route, client_time)
                VALUES (?, 'unhandledrejection', 'Error: 集成测试', '/assets/index.js',
                        'at Foo.vue:1', '/planner', '2026-12-16 09:00')
                """, userId);

        mockMvc.perform(get("/api/v1/admin/client-errors")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .param("kind", "unhandledrejection")
                        .param("keyword", "集成测试"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].username").value("admin"))
                .andExpect(jsonPath("$.data.items[0].kind").value("unhandledrejection"))
                .andExpect(jsonPath("$.data.items[0].route").value("/planner"))
                .andExpect(jsonPath("$.data.items[0].source").value("/assets/index.js"))
                .andExpect(jsonPath("$.data.items[0].stack").value("at Foo.vue:1"))
                .andExpect(jsonPath("$.data.items[0].clientTime").value("2026-12-16 09:00"));
    }

    @Test
    @DisplayName("时间窗倒置直接报参数错误，不静默交换")
    void reversedWindowIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/admin/login-logs")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .param("from", "2026-12-16T12:00:00")
                        .param("to", "2026-12-16T10:00:00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_INVALID.code()));

        mockMvc.perform(get("/api/v1/admin/client-errors")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .param("from", "2026-12-16T12:00:00")
                        .param("to", "2026-12-16T10:00:00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_INVALID.code()));
    }

    @Test
    @DisplayName("概览：四张表都有数字，趋势正好七天")
    void overviewHasFourTablesAndSevenDays() throws Exception {
        mockMvc.perform(get("/api/v1/admin/log-overview")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.audit.total").isNumber())
                .andExpect(jsonPath("$.data.login.todayIssues").isNumber())
                .andExpect(jsonPath("$.data.runtime.total").isNumber())
                .andExpect(jsonPath("$.data.error.today").isNumber())
                .andExpect(jsonPath("$.data.trend.length()").value(7))
                .andExpect(jsonPath("$.data.trend[6].day").isString())
                .andExpect(jsonPath("$.data.suspiciousIps").isArray());
    }

    @Test
    @DisplayName("概览里的今日增量会算上刚插入的失败事件")
    void overviewCountsFreshFailures() throws Exception {
        long userId = adminUserId();
        for (int i = 0; i < 3; i++) {
            jdbcTemplate.update("""
                    INSERT INTO auth_security_event
                        (user_id, event_type, description, client_ip, user_agent)
                    VALUES (?, 'LOGIN_FAILED', '概览计数测试', '10.8.8.8', 'JUnit')
                    """, userId);
        }

        mockMvc.perform(get("/api/v1/admin/log-overview")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.login.todayIssues").value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)));
    }

    @Test
    @DisplayName("可疑登录：同 IP 三连失败会被标记，并按次数排序")
    void suspiciousLoginsMarksRepeatedFailures() throws Exception {
        long userId = adminUserId();
        for (int i = 0; i < 3; i++) {
            jdbcTemplate.update("""
                    INSERT INTO auth_security_event
                        (user_id, event_type, description, client_ip, user_agent)
                    VALUES (?, 'LOGIN_FAILED', '撞库模拟', '10.7.7.7', 'JUnit')
                    """, userId);
        }

        mockMvc.perform(get("/api/v1/admin/suspicious-logins")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .param("hours", "1")
                        .param("threshold", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].clientIp").value("10.7.7.7"))
                .andExpect(jsonPath("$.data[0].failureCount").value(3))
                .andExpect(jsonPath("$.data[0].accounts").value("admin"));

        // 阈值抬高后同一个 IP 就不该再出现
        mockMvc.perform(get("/api/v1/admin/suspicious-logins")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .param("hours", "1")
                        .param("threshold", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.clientIp == '10.7.7.7')]").isEmpty());
    }

    private long adminUserId() {
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = 'admin'", Long.class);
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
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        String token = body.path("data").path("accessToken").asText();
        assertThat(token).isNotBlank();
        return "Bearer " + token;
    }
}
