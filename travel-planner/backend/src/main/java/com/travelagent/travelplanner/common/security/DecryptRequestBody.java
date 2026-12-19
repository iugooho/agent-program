package com.travelagent.travelplanner.common.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记在 {@code @RequestBody} 参数上：请求体可以是加密后的 JSON 字符串（格式见
 * {@link DecryptedRequestBodyAdvice}），框架在反序列化并校验（{@code @Valid}）之前先解密，
 * 再按普通 JSON 走 DTO 绑定与 Bean Validation。
 */
@Documented
@Target({ElementType.PARAMETER, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface DecryptRequestBody {
}
