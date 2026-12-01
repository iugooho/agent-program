package com.travelagent.travelplanner.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.hamcrest.Matchers.containsString;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.common.protection.Idempotent;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** URL 级角色规则和方法级 RBAC 注解的集成测试。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(SecurityAuthorizationTest.SecurityProbeController.class)
class SecurityAuthorizationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RateLimitFilter rateLimitFilter;

    @BeforeEach
    void resetProbe() {
        SecurityProbeController.resetIdempotentCalls();
    }

    @Test
    @DisplayName("未登录访问后台路径返回 401")
    void anonymousUserCannotAccessAdminPath() throws Exception {
        assertNotNull(rateLimitFilter);
        mockMvc.perform(get("/api/v1/admin/security-probe"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ErrorCode.UNAUTHENTICATED.code()));
    }

    @Test
    @DisplayName("普通用户访问后台路径返回 403")
    void standardUserCannotAccessAdminPath() throws Exception {
        mockMvc.perform(get("/api/v1/admin/security-probe")
                        .header(HttpHeaders.AUTHORIZATION, bearerByLogin("demo", "Demo123456")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.code()));
    }

    @Test
    @DisplayName("管理员可以访问后台路径")
    void adminCanAccessAdminPath() throws Exception {
        mockMvc.perform(get("/api/v1/admin/security-probe")
                        .header(HttpHeaders.AUTHORIZATION, bearerByLogin("admin", "Admin123456")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ApiResponse.CODE_SUCCESS))
                .andExpect(jsonPath("$.data").value("admin"));
    }

    @Test
    @DisplayName("本地管理员账号可以访问真实后台校验接口")
    void localAdminCanAccessRealAdminEndpoint() throws Exception {
        mockMvc.perform(get("/api/v1/admin/access-check")
                        .header(HttpHeaders.AUTHORIZATION, bearerByLogin("admin", "Admin123456")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value("admin"))
                .andExpect(jsonPath("$.data.role").value("SUPER_ADMIN"))
                .andExpect(jsonPath("$.data.accessGranted").value(true));
    }

    @Test
    @DisplayName("本地普通用户无法访问真实后台校验接口")
    void localStandardUserCannotAccessRealAdminEndpoint() throws Exception {
        mockMvc.perform(get("/api/v1/admin/access-check")
                        .header(HttpHeaders.AUTHORIZATION, bearerByLogin("demo", "Demo123456")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.code()));
    }

    @Test
    @DisplayName("方法级 PreAuthorize 拒绝普通用户并允许管理员")
    void methodSecurityEnforcesAdminRole() throws Exception {
        mockMvc.perform(get("/api/v1/internal/security-probe")
                        .header(HttpHeaders.AUTHORIZATION, bearerByLogin("demo", "Demo123456")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.code()));

        mockMvc.perform(get("/api/v1/internal/security-probe")
                        .header(HttpHeaders.AUTHORIZATION, bearerByLogin("admin", "Admin123456")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("admin"));
    }

    @Test
    @DisplayName("响应透传请求 ID 并带安全响应头")
    void responseCarriesRequestIdAndSecurityHeaders() throws Exception {
        mockMvc.perform(get("/api/v1/health")
                        .header(RequestIdFilter.HEADER_NAME, "request-12345"))
                .andExpect(status().isOk())
                .andExpect(header().string(RequestIdFilter.HEADER_NAME, "request-12345"))
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"));
    }

    @Test
    @DisplayName("Prometheus 指标仅管理员可读")
    void prometheusEndpointRequiresAdmin() throws Exception {
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ErrorCode.UNAUTHENTICATED.code()));

        mockMvc.perform(get("/actuator/prometheus")
                        .header(HttpHeaders.AUTHORIZATION, bearerByLogin("admin", "Admin123456")))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("相同幂等键只执行一次并重放首次响应")
    void idempotentRequestReplaysFirstResponse() throws Exception {
        String authorization = bearerByLogin("admin", "Admin123456");
        mockMvc.perform(post("/api/v1/internal/idempotency-probe")
                        .header(HttpHeaders.AUTHORIZATION, authorization)
                        .header(RequestProtectionFilter.IDEMPOTENCY_HEADER, "idem-key-0001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("run-1"));

        mockMvc.perform(post("/api/v1/internal/idempotency-probe")
                        .header(HttpHeaders.AUTHORIZATION, authorization)
                        .header(RequestProtectionFilter.IDEMPOTENCY_HEADER, "idem-key-0001"))
                .andExpect(status().isOk())
                .andExpect(header().string(RequestProtectionFilter.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.data").value("run-1"));

        mockMvc.perform(post("/api/v1/internal/idempotency-probe")
                        .header(HttpHeaders.AUTHORIZATION, authorization)
                        .header(RequestProtectionFilter.IDEMPOTENCY_HEADER, "idem-key-0002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("run-2"));
    }

    private String bearerByLogin(String username, String password) throws Exception {
        String body = objectMapper.writeValueAsString(java.util.Map.of(
                "loginType", "PASSWORD",
                "username", username,
                "password", password));
        String response = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String token = objectMapper.readTree(response).path("data").path("accessToken").asText();
        return "Bearer " + token;
    }

    /** 仅用于测试 URL 级和方法级 RBAC，不会注册到生产应用。 */
    @RestController
    static class SecurityProbeController {

        private static final AtomicInteger IDEMPOTENT_CALLS = new AtomicInteger();

        @GetMapping("/api/v1/admin/security-probe")
        ApiResponse<String> adminPath() {
            return ApiResponse.ok("admin");
        }

        @GetMapping("/api/v1/internal/security-probe")
        @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
        ApiResponse<String> methodProtected() {
            return ApiResponse.ok("admin");
        }

        @PostMapping("/api/v1/internal/idempotency-probe")
        @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
        @Idempotent
        ApiResponse<String> idempotentProbe() {
            return ApiResponse.ok("run-" + IDEMPOTENT_CALLS.incrementAndGet());
        }

        static void resetIdempotentCalls() {
            IDEMPOTENT_CALLS.set(0);
        }
    }
}
