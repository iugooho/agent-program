package com.travelagent.travelplanner.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.common.protection.CachedResponse;
import com.travelagent.travelplanner.common.protection.Idempotent;
import com.travelagent.travelplanner.common.protection.ReplayProtected;
import com.travelagent.travelplanner.common.protection.ReplayProtectionService;
import com.travelagent.travelplanner.common.protection.RequestProtectionStore;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.util.ContentCachingResponseWrapper;

/** 对带注解的 Controller 方法统一执行幂等和防重放保护。 */
@Component
public class RequestProtectionFilter extends OncePerRequestFilter {

    /** 幂等键请求头。 */
    public static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    /** 幂等响应重放标记。 */
    public static final String REPLAYED_HEADER = "Idempotency-Replayed";
    /** 秒级时间戳请求头。 */
    public static final String TIMESTAMP_HEADER = "X-Timestamp";
    /** 一次性随机串请求头。 */
    public static final String NONCE_HEADER = "X-Nonce";
    /** HMAC 签名请求头。 */
    public static final String SIGNATURE_HEADER = "X-Signature";

    private static final Pattern SAFE_IDEMPOTENCY_KEY =
            Pattern.compile("[A-Za-z0-9._:-]{8,128}");

    private final HandlerAnnotationResolver annotationResolver;
    private final RequestProtectionStore store;
    private final RequestProtectionProperties properties;
    private final ReplayProtectionService replayProtectionService;
    private final ObjectMapper objectMapper;

    /**
     * 创建过滤器。
     *
     * @param annotationResolver Controller 注解解析器
     * @param store 请求保护存储
     * @param properties 配置
     * @param replayProtectionService 防重放校验服务
     * @param objectMapper JSON 序列化工具
     */
    public RequestProtectionFilter(
            HandlerAnnotationResolver annotationResolver,
            RequestProtectionStore store,
            RequestProtectionProperties properties,
            ReplayProtectionService replayProtectionService,
            ObjectMapper objectMapper) {
        this.annotationResolver = annotationResolver;
        this.store = store;
        this.properties = properties;
        this.replayProtectionService = replayProtectionService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        HandlerMethod handlerMethod = annotationResolver.handlerMethod(request).orElse(null);
        boolean replayProtected = handlerMethod != null
                && handlerMethod.hasMethodAnnotation(ReplayProtected.class);
        boolean idempotent = handlerMethod != null
                && handlerMethod.hasMethodAnnotation(Idempotent.class);
        if (replayProtected && properties.replay().enabled() && !replayAllowed(request, response)) {
            return;
        }
        if (!idempotent || !properties.idempotency().enabled()) {
            filterChain.doFilter(request, response);
            return;
        }
        applyIdempotency(request, response, filterChain);
    }

    private void applyIdempotency(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String idempotencyKey = request.getHeader(IDEMPOTENCY_HEADER);
        if (idempotencyKey == null
                || !SAFE_IDEMPOTENCY_KEY.matcher(idempotencyKey.trim()).matches()) {
            writeError(response, ErrorCode.IDEMPOTENCY_KEY_INVALID);
            return;
        }
        String scope = identity(request) + "|" + request.getMethod() + "|"
                + requestUri(request) + "|" + idempotencyKey.trim();
        String key = sha256(scope);
        Optional<CachedResponse> cached = store.findResult(key);
        if (cached.isPresent()) {
            writeCached(response, cached.get());
            return;
        }
        Optional<String> lock = store.acquireLock(key, properties.idempotency().lockTtl());
        if (lock.isEmpty()) {
            cached = store.findResult(key);
            if (cached.isPresent()) {
                writeCached(response, cached.get());
            } else {
                writeError(response, ErrorCode.IDEMPOTENCY_IN_PROGRESS);
            }
            return;
        }
        ContentCachingResponseWrapper wrapper =
                new ContentCachingResponseWrapper(response);
        boolean saved = false;
        try {
            filterChain.doFilter(request, wrapper);
            if (wrapper.getStatus() >= 200 && wrapper.getStatus() < 300) {
                CachedResponse snapshot = new CachedResponse(
                        wrapper.getStatus(),
                        wrapper.getContentType(),
                        new String(wrapper.getContentAsByteArray(), StandardCharsets.UTF_8));
                store.saveResult(key, snapshot, properties.idempotency().ttl());
                saved = true;
            }
        } finally {
            if (!saved) {
                store.releaseLock(key, lock.get());
            }
            wrapper.copyBodyToResponse();
        }
    }

    private boolean replayAllowed(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        String timestamp = request.getHeader(TIMESTAMP_HEADER);
        String nonce = request.getHeader(NONCE_HEADER);
        String signature = request.getHeader(SIGNATURE_HEADER);
        boolean allowed = replayProtectionService.verify(
                request.getMethod(),
                requestUri(request),
                identity(request),
                timestamp,
                nonce,
                signature);
        if (!allowed) {
            writeError(response, ErrorCode.REPLAY_REJECTED);
        }
        return allowed;
    }

    private String identity(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()) {
            return authentication.getName();
        }
        return "ip:" + request.getRemoteAddr();
    }

    private String requestUri(HttpServletRequest request) {
        String query = request.getQueryString();
        return query == null || query.isBlank()
                ? request.getRequestURI()
                : request.getRequestURI() + "?" + query;
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 不可用", exception);
        }
    }

    private void writeCached(HttpServletResponse response, CachedResponse cached) throws IOException {
        response.setStatus(cached.status());
        if (cached.contentType() != null && !cached.contentType().isBlank()) {
            response.setContentType(cached.contentType());
        }
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader(REPLAYED_HEADER, "true");
        response.getWriter().write(cached.body());
    }

    private void writeError(HttpServletResponse response, ErrorCode errorCode) throws IOException {
        response.setStatus(errorCode.httpStatus());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(
                response.getWriter(), ApiResponse.error(errorCode.code(), errorCode.message()));
    }
}
