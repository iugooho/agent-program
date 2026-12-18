package com.travelagent.travelplanner.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * HTTP 访问日志过滤器：每个请求打一行「方法 路径 状态码 耗时 客户端 IP」。
 *
 * <p>只记录元信息，<b>不记录请求体和响应体</b>——body 里可能是行程内容、
 * 手机号、token，写进日志既泄露又让日志体积失控。</p>
 *
 * <p>跳过健康检查与静态资源：这两类请求频率高、信息量为零，
 * 记下来只会把真正的业务请求淹没。</p>
 */
public class HttpAccessLogFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(HttpAccessLogFilter.class);

    /** 访问日志用的 logger 名字，logback 里可以单独配级别。 */
    public static final String ACCESS_LOGGER = "ACCESS";

    private static final Set<String> SKIPPED_PATHS = Set.of(
            "/healthz", "/actuator/health", "/favicon.ico", "/error");

    /** 超过这个耗时就按 warn 打，方便捞慢接口。 */
    private static final long SLOW_THRESHOLD_MS = 2000L;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        if (SKIPPED_PATHS.contains(path)) {
            filterChain.doFilter(request, response);
            return;
        }
        long start = System.currentTimeMillis();
        try {
            filterChain.doFilter(request, response);
        } finally {
            long cost = System.currentTimeMillis() - start;
            String line = String.format("%s %s %d %dms ip=%s ua=%s",
                    request.getMethod(),
                    path,
                    response.getStatus(),
                    cost,
                    clientIp(request),
                    abbreviate(request.getHeader("User-Agent")));
            if (cost >= SLOW_THRESHOLD_MS || response.getStatus() >= 500) {
                log.warn("[{}] {}", ACCESS_LOGGER, line);
            } else if (log.isDebugEnabled()) {
                log.debug("[{}] {}", ACCESS_LOGGER, line);
            }
        }
    }

    /**
     * 取真实客户端 IP。
     *
     * <p>生产走 Nginx 反代，{@code getRemoteAddr()} 只会拿到 127.0.0.1，
     * 所以优先读 {@code X-Forwarded-For} 的第一段。注意这个头可以被伪造，
     * 这里只用于日志展示，不参与任何鉴权或限流判断。</p>
     */
    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }

    private String abbreviate(String value) {
        if (value == null) {
            return "-";
        }
        return value.length() <= 80 ? value : value.substring(0, 80) + "…";
    }
}
