package com.travelagent.travelplanner.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 请求编码过滤器：强制把请求体按 UTF-8 解码。
 *
 * <p>Tomcat 在请求体没有显式 charset 时会退回平台默认编码（本机中文 Windows 是 GBK），
 * 于是 {@code "杭州"} 的 UTF-8 字节被当成 GBK 读成 {@code "鏉窞"}。
 * 前端 Axios 默认只发 {@code application/json}，不带 {@code ;charset=utf-8}，
 * 这类请求就会静默乱码——不报错，只在库里留下脏数据。放在最前面统一改掉。</p>
 *
 * <p>只改编码，不动业务；Spring Boot 3 本身没有 {@code spring.http.encoding.*} 这个开关了，
 * 所以用过滤器显式声明。</p>
 *
 * <p>注意只设请求编码，不要给响应设 charset：响应一旦被标记 charset，
 * 头像接口这类二进制 Content-Type 会变成 {@code image/png;charset=UTF-8}，
 * 客户端按声明解码就拿到坏图。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestEncodingFilter extends OncePerRequestFilter {

    /** 统一使用的请求编码。 */
    private static final String ENCODING = StandardCharsets.UTF_8.name();

    /**
     * {@inheritDoc}
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getCharacterEncoding() == null || !ENCODING.equalsIgnoreCase(request.getCharacterEncoding())) {
            request.setCharacterEncoding(ENCODING);
        }
        chain.doFilter(request, response);
    }
}
