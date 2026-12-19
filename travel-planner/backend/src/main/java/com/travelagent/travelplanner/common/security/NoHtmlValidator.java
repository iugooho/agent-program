package com.travelagent.travelplanner.common.security;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.regex.Pattern;

/**
 * {@link NoHtml} 的校验实现：null、空串或全空白视为通过；命中 HTML 标签、
 * {@code javascript:}/{@code vbscript:}/{@code data:text/html} 伪协议或 {@code on*=` 内联事件即失败。
 * 普通符号（例如 "3<5"、"a&b"、"<3" 后没有字母）不会命中。
 */
public class NoHtmlValidator implements ConstraintValidator<NoHtml, String> {

    private static final Pattern DANGEROUS = Pattern.compile(
            "(?i)<\\s*/?\\s*[a-z!]"
                    + "|javascript\\s*:"
                    + "|vbscript\\s*:"
                    + "|data\\s*:\\s*text/html"
                    + "|on[a-z]+\\s*=");

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank()) {
            return true;
        }
        return !DANGEROUS.matcher(value).find();
    }
}
