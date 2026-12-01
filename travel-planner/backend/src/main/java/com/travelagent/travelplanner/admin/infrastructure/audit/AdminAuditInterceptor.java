package com.travelagent.travelplanner.admin.infrastructure.audit;

import com.travelagent.travelplanner.admin.application.AdminAuditContext;
import com.travelagent.travelplanner.admin.application.AdminAuditService;
import com.travelagent.travelplanner.admin.domain.AdminModels.AuditLog;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 后台操作日志拦截器：后台的每一个写请求都留痕。
 *
 * <p>只拦 {@code /api/v1/admin/**} 且方法为 POST/PUT/PATCH/DELETE 的请求；
 * 读接口不记录，避免把审计表刷满。业务层可用 {@link AdminAuditContext#describe} 补充目标与变更细节。</p>
 *
 * <p>写日志失败只打 warn，不影响业务响应——审计表挂了不应该让管理后台不可用。</p>
 */
public class AdminAuditInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AdminAuditInterceptor.class);

    /** 需要留痕的请求方法。 */
    private static final Set<String> MUTATING_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    /** 后台接口前缀。 */
    private static final String ADMIN_PREFIX = "/api/v1/admin/";

    private final AdminAuditService adminAuditService;

    /**
     * 创建拦截器。
     *
     * @param adminAuditService 操作日志服务
     */
    public AdminAuditInterceptor(AdminAuditService adminAuditService) {
        this.adminAuditService = adminAuditService;
    }

    @Override
    public void afterCompletion(
            HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        String path = request.getRequestURI();
        if (path == null || !path.startsWith(ADMIN_PREFIX) || !MUTATING_METHODS.contains(request.getMethod())) {
            return;
        }
        try {
            AuthenticatedUser actor = currentActor();
            AuditLog entry = new AuditLog(
                    0L,
                    actor == null ? null : actor.id(),
                    actor == null ? null : actor.username(),
                    actor == null ? null : actor.role(),
                    request.getMethod() + " " + path,
                    AdminAuditContext.targetType(request),
                    AdminAuditContext.targetId(request),
                    AdminAuditContext.detail(request),
                    request.getMethod(),
                    trim(path, 255),
                    response.getStatus(),
                    trim(request.getRemoteAddr(), 64),
                    null);
            adminAuditService.record(entry);
        } catch (RuntimeException exception) {
            log.warn("写后台操作日志失败：{} {}", request.getMethod(), path, exception);
        }
    }

    private static AuthenticatedUser currentActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        return null;
    }

    private static String trim(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
