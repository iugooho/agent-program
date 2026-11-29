package com.travelagent.travelplanner.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * 安全配置骨架：健康检查与接口文档放行，其余接口需要认证。
 *
 * <p>{@code /internal/**} 是服务间接口（Python agent-service 调用 Java 的工具端点与回调），
 * 这条链路没有用户身份，因此不走登录态，改由 {@link InternalTokenFilter} 校验
 * {@code X-Internal-Token}。过滤器先于认证链执行，令牌不对直接 401。</p>
 *
 * <p>登录签发 JWT、按角色做接口授权（@PreAuthorize）等业务规则请在业务代码里补齐；
 * 生产环境还要把 CORS、CSRF、限流策略一起定下来。</p>
 */
@Configuration
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    /** 仅本地联调开关：登录页还没做，打开后行程接口免登录。生产 profile 不配置即为 false。 */
    private final boolean permitTrips;

    /**
     * 构造配置。
     *
     * @param permitTrips 是否放开 /api/v1/trips/** 的登录态，默认 false
     */
    public SecurityConfig(@Value("${app.security.permit-trips:false}") boolean permitTrips) {
        this.permitTrips = permitTrips;
    }

    /**
     * HTTP 安全规则。
     *
     * @param http Spring Security 的 HTTP 配置入口
     * @param internalTokenFilter 内部接口令牌过滤器
     * @return 安全过滤链
     * @throws Exception 配置异常
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, InternalTokenFilter internalTokenFilter)
            throws Exception {
        http.csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers("/api/v1/health", "/api/v1/demo/hello", "/actuator/health",
                            "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html")
                            .permitAll()
                            // 内部接口的鉴权在 InternalTokenFilter 里完成，这里放行避免再叠加登录态
                            .requestMatchers("/internal/**").permitAll();
                    if (permitTrips) {
                        log.warn("本地联调模式：/api/v1/trips/**、/api/v1/admin/** 免登录，生产环境必须关闭");
                        auth.requestMatchers("/api/v1/trips/**").permitAll();
                        // 后台看板与话术配置：本地没接登录体系，跟着同一个开关放行；
                        // 生产关掉 permit-trips 后自然回到"必须登录"
                        auth.requestMatchers("/api/v1/admin/**").permitAll();
                    }
                    auth.anyRequest().authenticated();
                })
                .addFilterBefore(internalTokenFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
