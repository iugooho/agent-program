package com.travelagent.travelplanner.common.protection;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记需要幂等保护的写接口。
 *
 * <p>客户端必须提交 {@code Idempotency-Key}。同一用户、同一接口和同一键在有效期内只会执行一次，
 * 后续请求直接返回第一次的 HTTP 状态和响应体。</p>
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Idempotent {
}
