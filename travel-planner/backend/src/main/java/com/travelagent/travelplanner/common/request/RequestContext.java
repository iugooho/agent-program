package com.travelagent.travelplanner.common.request;

import org.slf4j.MDC;

/** 当前请求的可观测上下文。 */
public final class RequestContext {

    /** 日志和审计记录共用的 MDC 键。 */
    public static final String REQUEST_ID_MDC_KEY = "requestId";

    private RequestContext() {
    }

    /**
     * 读取当前请求 ID。
     *
     * @return 请求 ID；不在 HTTP 请求线程中时返回 null
     */
    public static String currentRequestId() {
        return MDC.get(REQUEST_ID_MDC_KEY);
    }
}
