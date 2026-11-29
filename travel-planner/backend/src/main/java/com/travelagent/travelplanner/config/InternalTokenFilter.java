package com.travelagent.travelplanner.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.common.error.ErrorCode;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 内部接口令牌校验：{@code /internal/**} 只允许携带 {@code X-Internal-Token} 的服务端调用。
 *
 * <p>为什么用过滤器而不是登录态：这条链路上没有用户，调用方是 Python 的 agent-service。
 * 它既不该拿到用户 JWT，也不该走会话，所以用共享令牌 + 常量时间比较；
 * 令牌不匹配一律 401，且不透露"是缺了还是错了"。</p>
 *
 * <p>注意：这个过滤器只管令牌，不管业务；内部接口的业务校验仍在 Controller / Service 里。</p>
 *
 * <p>刻意不加 {@code @Component}：组件扫描会把过滤器塞进每个 {@code @WebMvcTest} 切片，
 * 逼迫所有切片去凑 {@link AgentServiceProperties}。改由配置类显式声明 bean，
 * 只有完整应用上下文才装配它。</p>
 */
public class InternalTokenFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(InternalTokenFilter.class);

    /** 内部接口前缀，只有这个前缀会走令牌校验。 */
    private static final String INTERNAL_PREFIX = "/internal/";

    /** 内部令牌请求头。 */
    private static final String TOKEN_HEADER = "X-Internal-Token";

    private final AgentServiceProperties properties;

    private final ObjectMapper objectMapper;

    /**
     * 构造过滤器。
     *
     * @param properties 智能体服务连接参数（含内部令牌）
     * @param objectMapper JSON 序列化器，用于输出统一响应
     */
    public InternalTokenFilter(AgentServiceProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!request.getRequestURI().startsWith(INTERNAL_PREFIX)) {
            chain.doFilter(request, response);
            return;
        }
        String provided = request.getHeader(TOKEN_HEADER);
        if (provided == null || !sameToken(provided, properties.internalToken())) {
            log.warn("内部接口令牌校验失败 path={} remote={}", request.getRequestURI(), request.getRemoteAddr());
            writeUnauthenticated(response);
            return;
        }
        chain.doFilter(request, response);
    }

    /**
     * 常量时间比较，避免按字节短路带来的时序侧信道。
     *
     * @param provided 请求头里的令牌
     * @param expected 配置里的令牌
     * @return 是否一致
     */
    private boolean sameToken(String provided, String expected) {
        return MessageDigest.isEqual(
                provided.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 输出 401 的统一响应，形状与其他接口一致，方便调用方按 code 分支。
     *
     * @param response HTTP 响应
     * @throws IOException 写响应失败
     */
    private void writeUnauthenticated(HttpServletResponse response) throws IOException {
        response.setStatus(ErrorCode.UNAUTHENTICATED.httpStatus());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(
                response.getWriter(),
                ApiResponse.error(ErrorCode.UNAUTHENTICATED.code(), ErrorCode.UNAUTHENTICATED.message()));
    }
}
