package com.travelagent.travelplanner.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.JwtAuthenticationFilter;
import com.travelagent.travelplanner.common.error.ErrorCode;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import com.travelagent.travelplanner.auth.config.AuthProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;

/** HTTP 安全和 JWT 认证配置。 */
@Configuration
@EnableMethodSecurity
@EnableConfigurationProperties({AuthProperties.class, RequestProtectionProperties.class})
public class SecurityConfig {

    private static final String CONTENT_SECURITY_POLICY =
            // Swagger UI 自身使用内联启动脚本，生产前端页面由 Nginx 使用更严格的 CSP。
            "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; "
                    + "img-src 'self' data:; font-src 'self' data:; connect-src 'self' ws: wss:; "
                    + "object-src 'none'; base-uri 'self'; frame-ancestors 'none'; form-action 'self'";

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final ObjectMapper objectMapper;
    private final RequestProtectionFilter requestProtectionFilter;

    /**
     * 创建安全配置。
     *
     * @param jwtAuthenticationFilter JWT 过滤器
     * @param objectMapper JSON 序列化工具
     * @param requestProtectionFilter 幂等与防重放过滤器
     */
    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            ObjectMapper objectMapper,
            RequestProtectionFilter requestProtectionFilter) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.objectMapper = objectMapper;
        this.requestProtectionFilter = requestProtectionFilter;
    }

    /**
     * HTTP 安全规则。
     *
     * @param http Spring Security 配置入口
     * @return 安全过滤链
     * @throws Exception 配置异常
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, InternalTokenFilter internalTokenFilter)
            throws Exception {
        http.csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                        .referrerPolicy(referrer -> referrer.policy(
                                ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .frameOptions(frame -> frame.deny())
                        .contentTypeOptions(Customizer.withDefaults()))
                .authorizeHttpRequests(auth -> auth
                        // Spring Security 6 默认对 ASYNC/ERROR 派发也跑一遍授权。SSE（SseEmitter）
                        // 完成时容器会重新派发，那条线程上没有 SecurityContext，于是被判定
                        // Access Denied，又因为响应早已提交，只能打一条 "response already committed"
                        // 的 ERROR 日志——流本身没事，日志却像出了严重故障。
                        // 这几条派发是同一个请求的下半场，入口处已经鉴过权了，直接放过。
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .requestMatchers(
                                "/api/v1/health",
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html",
                                // 浏览器 WebSocket 带不了 Authorization 头，所以 /ws 在这层放行，
                                // 真正的身份校验在 StompHandshakeAuthInterceptor 里做（token 放查询参数）
                                "/ws",
                                // 内部接口（Python agent-service 调用）：不走登录态，由 InternalTokenFilter 校验 X-Internal-Token
                                "/internal/**",
                                "/error")
                        .permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/actuator/**").hasAuthority("admin.console.access")
                        .requestMatchers(HttpMethod.GET, "/api/v1/users/avatars/**").permitAll()
                        .requestMatchers("/api/v1/admin/**").hasAuthority("admin.console.access")
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/auth/register",
                                "/api/v1/auth/login",
                                "/api/v1/auth/refresh",
                                "/api/v1/auth/email-code",
                                "/api/v1/auth/captcha/challenge")
                        .permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, exception) ->
                                writeSecurityError(response, ErrorCode.UNAUTHENTICATED))
                        .accessDeniedHandler((request, response, exception) ->
                                writeSecurityError(response, ErrorCode.FORBIDDEN)))
                .addFilterBefore(internalTokenFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(requestProtectionFilter, JwtAuthenticationFilter.class)
                .addFilterAfter(new HttpAccessLogFilter(), RequestProtectionFilter.class);
        return http.build();
    }

    /**
     * BCrypt 密码编码器。
     *
     * @return 编码器
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    private void writeSecurityError(HttpServletResponse response, ErrorCode errorCode) throws IOException {
        response.setStatus(errorCode.httpStatus());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ApiResponse.error(errorCode.code(), errorCode.message()));
    }
}
