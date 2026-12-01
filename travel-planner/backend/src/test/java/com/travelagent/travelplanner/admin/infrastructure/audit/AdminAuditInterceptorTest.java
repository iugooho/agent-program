package com.travelagent.travelplanner.admin.infrastructure.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.travelagent.travelplanner.admin.application.AdminAuditService;
import com.travelagent.travelplanner.admin.domain.AdminModels.AuditLog;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** 操作日志拦截器单元测试：只记写请求，操作人来自登录态。 */
class AdminAuditInterceptorTest {

    private AdminAuditService auditService;
    private AdminAuditInterceptor interceptor;

    @BeforeEach
    void setUp() {
        auditService = mock(AdminAuditService.class);
        interceptor = new AdminAuditInterceptor(auditService);
        AuthenticatedUser actor = new AuthenticatedUser(
                7L, "admin", "ADMIN", "session-1", List.of("ADMIN"), List.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("读接口不写日志，避免审计表被查询刷满")
    void skipsReadRequests() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/admin/users");
        MockHttpServletResponse response = new MockHttpServletResponse();

        interceptor.afterCompletion(request, response, new Object(), null);

        verify(auditService, never()).record(any());
    }

    @Test
    @DisplayName("非后台路径不写日志")
    void skipsNonAdminPaths() {
        MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/v1/trips/1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        interceptor.afterCompletion(request, response, new Object(), null);

        verify(auditService, never()).record(any());
    }

    @Test
    @DisplayName("后台写请求记录操作人、动作与状态码")
    void recordsMutatingAdminRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/v1/admin/users/3/status");
        request.setRemoteAddr("127.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(200);

        interceptor.afterCompletion(request, response, new Object(), null);

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditService).record(captor.capture());
        AuditLog log = captor.getValue();
        assertEquals(7L, log.actorId());
        assertEquals("admin", log.actorName());
        assertEquals("PUT /api/v1/admin/users/3/status", log.action());
        assertEquals(200, log.statusCode());
        assertEquals("127.0.0.1", log.clientIp());
    }
}
