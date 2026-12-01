package com.travelagent.travelplanner.admin.infrastructure.audit;

import com.travelagent.travelplanner.admin.application.AdminAuditService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 注册后台操作日志拦截器。
 *
 * <p>用 {@link ObjectProvider} 取服务：单元测试的 WebMvc 切片里没有完整容器，
 * 拿不到 Bean 时静静地不注册，不让整个测试上下文起不来。</p>
 */
@Configuration
public class AdminAuditWebConfig implements WebMvcConfigurer {

    private final ObjectProvider<AdminAuditService> auditServiceProvider;

    /**
     * 创建配置。
     *
     * @param auditServiceProvider 操作日志服务（可能不存在）
     */
    public AdminAuditWebConfig(ObjectProvider<AdminAuditService> auditServiceProvider) {
        this.auditServiceProvider = auditServiceProvider;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        AdminAuditService auditService = auditServiceProvider.getIfAvailable();
        if (auditService == null) {
            return;
        }
        registry.addInterceptor(new AdminAuditInterceptor(auditService))
                .addPathPatterns("/api/v1/admin/**");
    }
}
