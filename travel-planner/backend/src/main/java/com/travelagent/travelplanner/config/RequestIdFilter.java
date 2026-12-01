package com.travelagent.travelplanner.config;

import com.travelagent.travelplanner.common.request.RequestContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 为每个请求建立稳定 requestId。
 *
 * <p>调用方传入合法 {@code X-Request-Id} 时原样透传，否则生成 UUID。该值同时写入响应头、
 * MDC 日志上下文和后续审计记录，便于把网关日志、应用日志与业务操作串联起来。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    /** 请求与响应共用的请求 ID 头。 */
    public static final String HEADER_NAME = "X-Request-Id";

    private static final String REQUEST_ATTRIBUTE =
            RequestIdFilter.class.getName() + ".requestId";
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("[A-Za-z0-9._:-]{8,128}");

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String requestId = requestId(request);
        String previous = MDC.get(RequestContext.REQUEST_ID_MDC_KEY);
        MDC.put(RequestContext.REQUEST_ID_MDC_KEY, requestId);
        response.setHeader(HEADER_NAME, requestId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            if (previous == null) {
                MDC.remove(RequestContext.REQUEST_ID_MDC_KEY);
            } else {
                MDC.put(RequestContext.REQUEST_ID_MDC_KEY, previous);
            }
        }
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    private String requestId(HttpServletRequest request) {
        Object existing = request.getAttribute(REQUEST_ATTRIBUTE);
        if (existing instanceof String requestId) {
            return requestId;
        }
        String supplied = request.getHeader(HEADER_NAME);
        String requestId = supplied != null && SAFE_REQUEST_ID.matcher(supplied.trim()).matches()
                ? supplied.trim()
                : UUID.randomUUID().toString();
        request.setAttribute(REQUEST_ATTRIBUTE, requestId);
        return requestId;
    }
}
