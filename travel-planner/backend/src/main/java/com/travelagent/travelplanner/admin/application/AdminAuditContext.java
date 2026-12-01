package com.travelagent.travelplanner.admin.application;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 操作日志上下文：业务代码声明"我这次改的是谁"，拦截器统一负责落库。
 *
 * <p>这样做的好处是日志只写一条——拦截器保证覆盖面（任何后台写请求都有记录），
 * 业务代码只补充它比路径更清楚的部分（目标类型、目标主键、变更前后）。</p>
 */
public final class AdminAuditContext {

    private static final String TARGET_TYPE = "admin.audit.targetType";
    private static final String TARGET_ID = "admin.audit.targetId";
    private static final String DETAIL = "admin.audit.detail";

    private AdminAuditContext() {
    }

    /**
     * 声明本次请求操作的目标与细节。
     *
     * @param targetType 目标类型
     * @param targetId 目标主键
     * @param detail 细节描述
     */
    public static void describe(String targetType, String targetId, String detail) {
        HttpServletRequest request = currentRequest();
        if (request == null) {
            return;
        }
        request.setAttribute(TARGET_TYPE, targetType);
        request.setAttribute(TARGET_ID, targetId);
        request.setAttribute(DETAIL, detail);
    }

    /**
     * 读取目标类型。
     *
     * @param request 当前请求
     * @return 目标类型，未声明时为 null
     */
    public static String targetType(HttpServletRequest request) {
        return attribute(request, TARGET_TYPE);
    }

    /**
     * 读取目标主键。
     *
     * @param request 当前请求
     * @return 目标主键，未声明时为 null
     */
    public static String targetId(HttpServletRequest request) {
        return attribute(request, TARGET_ID);
    }

    /**
     * 读取细节描述。
     *
     * @param request 当前请求
     * @return 细节，未声明时为 null
     */
    public static String detail(HttpServletRequest request) {
        return attribute(request, DETAIL);
    }

    private static String attribute(HttpServletRequest request, String name) {
        Object value = request.getAttribute(name);
        return value == null ? null : value.toString();
    }

    private static HttpServletRequest currentRequest() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            return servletAttributes.getRequest();
        }
        return null;
    }
}
