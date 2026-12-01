package com.travelagent.travelplanner.common.protection;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记需要签名和时间窗校验的接口。
 *
 * <p>调用方提交 {@code X-Timestamp}、{@code X-Nonce} 和 {@code X-Signature}。签名原文为
 * {@code METHOD + "\\n" + URI + "\\n" + identity + "\\n" + timestamp + "\\n" + nonce}。</p>
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ReplayProtected {
}
