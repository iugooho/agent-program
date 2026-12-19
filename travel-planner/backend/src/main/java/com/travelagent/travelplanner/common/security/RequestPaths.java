package com.travelagent.travelplanner.common.security;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import org.springframework.web.util.UriUtils;

/**
 * 请求路径归一化工具。
 *
 * <p>Spring MVC 匹配处理器时会解码 {@code %XX} 并去掉路径段里的矩阵参数（{@code ;name=value}），
 * 而 {@link HttpServletRequest#getRequestURI()} 返回的是未解码的原始路径。若安全过滤器直接拿原始
 * 路径做 {@code /api/} 前缀判断，{@code /%61pi/v1/users/me} 或 {@code /api;x=1/v1/users/me} 这类
 * 写法会绕过来源校验、摘要校验、内部令牌校验与限流却仍能命中 Controller。本工具先按与
 * Spring 一致的语义归一化，再供过滤器判断。</p>
 */
public final class RequestPaths {

    private RequestPaths() {
    }

    /**
     * 归一化请求路径：解码百分号转义、去掉矩阵参数、折叠重复斜杠。
     *
     * @param request 请求
     * @return 归一化后的路径（以 {@code /} 开头，无尾斜杠；根路径返回 {@code /}）
     */
    public static String normalized(HttpServletRequest request) {
        String raw = request.getRequestURI();
        if (raw == null || raw.isEmpty()) {
            return "/";
        }
        String decoded;
        try {
            decoded = UriUtils.decode(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            return raw;
        }
        StringBuilder out = new StringBuilder(decoded.length());
        for (String segment : decoded.split("/", -1)) {
            int semicolon = segment.indexOf(';');
            String clean = semicolon >= 0 ? segment.substring(0, semicolon) : segment;
            if (clean.isEmpty()) {
                continue;
            }
            out.append('/').append(clean);
        }
        return out.length() == 0 ? "/" : out.toString();
    }

    /**
     * 判断请求是否落在 {@code /api/} 前缀下（归一化后判断）。
     *
     * @param request 请求
     * @return 是否属于 API 路径
     */
    public static boolean isApiRequest(HttpServletRequest request) {
        return normalized(request).startsWith("/api/");
    }

    /**
     * 判断请求是否落在 {@code /internal/} 前缀下（归一化后判断）。
     *
     * @param request 请求
     * @return 是否属于内部接口路径
     */
    public static boolean isInternalRequest(HttpServletRequest request) {
        return normalized(request).startsWith("/internal/");
    }
}
