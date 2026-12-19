package com.travelagent.travelplanner.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.common.error.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 传输数据完整性校验过滤器。
 *
 * <p>对 {@code /api/**} 下的 JSON 写请求（POST/PUT/PATCH/DELETE 且有请求体）计算请求体
 * SHA-256，与请求头 {@code X-Content-SHA256}（十六进制，小写）常量时间比对。开启后：
 * 缺少摘要头且 {@code required=true} 返回 400；摘要不匹配返回 400；校验通过后把缓存体
 * 交给下游，行为与未开启时一致。默认关闭（{@code app.security.transport-integrity.enabled=false}）。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 15)
public class ContentIntegrityFilter extends OncePerRequestFilter {

    /** 请求体摘要请求头。 */
    public static final String DIGEST_HEADER = "X-Content-SHA256";

    /** 请求体默认大小上限（字节）：2 MiB，超过即拒绝，避免在读体校验摘要时被超大请求拖垮。 */
    public static final int DEFAULT_MAX_BODY_BYTES = 2 * 1024 * 1024;

    private static final Set<String> MUTATING_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final boolean enabled;
    private final boolean required;
    private final int maxBodyBytes;
    private final ObjectMapper objectMapper;

    /**
     * 创建过滤器（默认请求体上限 {@value #DEFAULT_MAX_BODY_BYTES} 字节）。
     *
     * @param enabled 是否启用完整性校验
     * @param required 缺少摘要头时是否拒绝
     * @param objectMapper JSON 序列化工具
     */
    public ContentIntegrityFilter(boolean enabled, boolean required, ObjectMapper objectMapper) {
        this(enabled, required, DEFAULT_MAX_BODY_BYTES, objectMapper);
    }

    /**
     * 创建过滤器。
     *
     * @param enabled 是否启用完整性校验
     * @param required 缺少摘要头时是否拒绝
     * @param maxBodyBytes 请求体大小上限（字节），0 或负数表示不限制
     * @param objectMapper JSON 序列化工具
     */
    @Autowired
    public ContentIntegrityFilter(
            @Value("${app.security.transport-integrity.enabled:false}") boolean enabled,
            @Value("${app.security.transport-integrity.required:true}") boolean required,
            @Value("${app.security.transport-integrity.max-body-bytes:" + DEFAULT_MAX_BODY_BYTES + "}")
            int maxBodyBytes,
            ObjectMapper objectMapper) {
        this.enabled = enabled;
        this.required = required;
        this.maxBodyBytes = maxBodyBytes;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        if (!enabled || !isApplicable(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        byte[] body = readBody(request.getInputStream());
        if (body == null) {
            writeError(response, ErrorCode.REQUEST_BODY_TOO_LARGE);
            return;
        }
        if (body.length == 0) {
            filterChain.doFilter(request, response);
            return;
        }
        String header = request.getHeader(DIGEST_HEADER);
        if (header == null || header.isBlank()) {
            if (required) {
                writeError(response, ErrorCode.CONTENT_DIGEST_MISSING);
                return;
            }
            filterChain.doFilter(new CachedBodyHttpServletRequest(request, body), response);
            return;
        }
        String expected = sha256Hex(body);
        boolean matched = MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                header.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
        if (!matched) {
            writeError(response, ErrorCode.CONTENT_DIGEST_MISMATCH);
            return;
        }
        filterChain.doFilter(new CachedBodyHttpServletRequest(request, body), response);
    }

    /**
     * 读取请求体字节；超过上限时返回 null（调用方回 413），避免把超大请求整个读进内存。
     */
    private byte[] readBody(InputStream input) throws IOException {
        if (maxBodyBytes <= 0) {
            return input.readAllBytes();
        }
        byte[] data = input.readNBytes(maxBodyBytes + 1);
        return data.length > maxBodyBytes ? null : data;
    }

    private boolean isApplicable(HttpServletRequest request) {
        if (!RequestPaths.isApiRequest(request)) {
            return false;
        }
        if (!MUTATING_METHODS.contains(request.getMethod().toUpperCase(Locale.ROOT))) {
            return false;
        }
        String contentType = request.getContentType();
        return contentType != null && contentType.toLowerCase(Locale.ROOT).contains("application/json");
    }

    /**
     * 计算字节数组的 SHA-256 十六进制摘要（小写）。
     *
     * @param body 请求体字节
     * @return 64 位十六进制摘要
     */
    public static String sha256Hex(byte[] body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(body));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("JVM 不支持 SHA-256", exception);
        }
    }

    private void writeError(HttpServletResponse response, ErrorCode errorCode) throws IOException {
        response.setStatus(errorCode.httpStatus());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ApiResponse.error(errorCode.code(), errorCode.message()));
    }
}
