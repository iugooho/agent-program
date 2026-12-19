package com.travelagent.travelplanner.common.security;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 禁止自由文本包含 HTML 标签、脚本伪协议与内联事件属性。
 *
 * <p>用于昵称、签名、简介这类会回显到页面的字段，服务端在参数校验阶段拒绝，
 * 前端渲染仍保持默认转义，两层都不依赖对方。</p>
 */
@Documented
@Constraint(validatedBy = NoHtmlValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.METHOD, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface NoHtml {

    /**
     * 校验失败的提示文案。
     *
     * @return 提示文案
     */
    String message() default "内容不允许包含 HTML 标签或脚本";

    /**
     * 校验分组。
     *
     * @return 分组
     */
    Class<?>[] groups() default {};

    /**
     * 负载。
     *
     * @return 负载
     */
    Class<? extends Payload>[] payload() default {};
}
