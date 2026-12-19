package com.travelagent.travelplanner.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.common.error.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 跨站请求伪造（CSRF）防护：写方法来源校验。
 *
 * <p>系统使用 Authorization 请求头承载 JWT（不依赖 Cookie），天然不受经典 Cookie CSRF 影响；
 * 本过滤器作为纵深防御，对 {@code /api/**} 的 POST/PUT/PATCH/DELETE：</p>
 * <ul>
 *   <li>带 {@code Origin} 头时，必须与当前请求同源，或在 {@code app.cors.allowed-origins} 中；</li>
 *   <li>没有 {@code Origin} 但有 {@code Referer} 时，按 Referer 的来源判断；</li>
 *   <li>两者都没有（curl、服务间调用等非浏览器请求）时放行；</li>
 *   <li>{@code Origin: null}（沙箱 iframe、file:// 页面）一律拒绝。</li>
 * </ul>
 * <p>默认开启，可用 {@code app.security.csrf.origin-check-enabled=false} 关闭。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 16)
public class OriginCheckFilter extends OncePerRequestFilter {

    private static final Set<String> MUTATING_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final boolean enabled;
    private final List<String> allowedOrigins;
    private final ObjectMapper objectMapper;

    /**
     * 创建过滤器。
     *
     * @param enabled 是否启用来源校验
     * @param allowedOrigins 允许的跨源来源（逗号分隔）
     * @param objectMapper JSON 工具
     */
    public OriginCheckFilter(
            @Value("${app.security.csrf.origin-check-enabled:true}") boolean enabled,
            @Value("${app.cors.allowed-origins:http://localhost:5173,http://localhost:5174}") String allowedOrigins,
            ObjectMapper objectMapper) {
        this.enabled = enabled;
        this.allowedOrigins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .map(OriginCheckFilter::normalizeOrigin)
                .collect(Collectors.toList());
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        if (enabled && isApplicable(request) && !isAllowedOrigin(request)) {
            response.setStatus(ErrorCode.FORBIDDEN.httpStatus());
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(response.getWriter(),
                    ApiResponse.error(ErrorCode.FORBIDDEN.code(), "跨站请求来源不被允许"));
            return;
        }
        filterChain.doFilter(request, response);
    }

    private boolean isApplicable(HttpServletRequest request) {
        return RequestPaths.isApiRequest(request)
                && MUTATING_METHODS.contains(request.getMethod().toUpperCase(Locale.ROOT));
    }

    private boolean isAllowedOrigin(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin == null || origin.isBlank()) {
            String referer = request.getHeader("Referer");
            if (referer == null || referer.isBlank()) {
                return true;
            }
            origin = originOf(referer);
            if (origin == null) {
                return false;
            }
        }
        String normalized = normalizeOrigin(origin);
        if (normalized == null || "null".equals(normalized)) {
            return false;
        }
        if (allowedOrigins.contains(normalized)) {
            return true;
        }
        return isSameOrigin(request, normalized);
    }

    private boolean isSameOrigin(HttpServletRequest request, String normalizedOrigin) {
        String host = request.getHeader("Host");
        if (host == null || host.isBlank()) {
            return false;
        }
        String hostValue = host.trim().toLowerCase(Locale.ROOT);
        String declaredScheme = request.getScheme() == null ? "http" : request.getScheme().toLowerCase(Locale.ROOT);
        for (String scheme : candidateSchemes(request, declaredScheme)) {
            if ((scheme + "://" + hostValue).equals(normalizedOrigin)
                    || (scheme + "://" + stripDefaultPort(scheme, hostValue)).equals(normalizedOrigin)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 取请求的有效协议：请求自身协议，加上反向代理（nginx 等）设置的 {@code X-Forwarded-Proto}
     * 首值。TLS 在代理层终止时后端看到的 scheme 是 http，需借助转发头才能与浏览器的 https Origin 对上。
     */
    private static List<String> candidateSchemes(HttpServletRequest request, String declaredScheme) {
        List<String> schemes = new ArrayList<>();
        schemes.add(declaredScheme);
        String forwarded = request.getHeader("X-Forwarded-Proto");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].trim().toLowerCase(Locale.ROOT);
            if (("http".equals(first) || "https".equals(first)) && !schemes.contains(first)) {
                schemes.add(first);
            }
        }
        return schemes;
    }

    private static String stripDefaultPort(String scheme, String host) {
        if ("http".equals(scheme) && host.endsWith(":80")) {
            return host.substring(0, host.length() - 3);
        }
        if ("https".equals(scheme) && host.endsWith(":443")) {
            return host.substring(0, host.length() - 4);
        }
        return host;
    }

    private static String originOf(String referer) {
        try {
            URI uri = URI.create(referer);
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static String normalizeOrigin(String origin) {
        if (origin == null) {
            return null;
        }
        String value = origin.trim().toLowerCase(Locale.ROOT);
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }
}
