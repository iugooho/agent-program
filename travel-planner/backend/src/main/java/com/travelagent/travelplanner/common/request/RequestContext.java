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

    /**
     * 在指定请求 ID 的日志上下文里执行动作。
     *
     * <p>SSE 心跳、异步生成和调度线程不会继承发起请求的 MDC，日志会丢 requestId。
     * 调用方在请求线程里先取出 {@link #currentRequestId()}，再在异步任务外层用本方法
     * 恢复上下文即可；执行完会还原线程原有的值，不会把 requestId 泄漏给后续任务。</p>
     *
     * @param requestId 请求 ID，为空时直接执行
     * @param action 要执行的动作
     */
    public static void runWith(String requestId, Runnable action) {
        if (requestId == null || requestId.isBlank()) {
            action.run();
            return;
        }
        String previous = MDC.get(REQUEST_ID_MDC_KEY);
        MDC.put(REQUEST_ID_MDC_KEY, requestId);
        try {
            action.run();
        } finally {
            if (previous == null) {
                MDC.remove(REQUEST_ID_MDC_KEY);
            } else {
                MDC.put(REQUEST_ID_MDC_KEY, previous);
            }
        }
    }
}
