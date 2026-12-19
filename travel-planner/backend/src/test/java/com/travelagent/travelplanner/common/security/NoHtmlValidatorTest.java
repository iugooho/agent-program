package com.travelagent.travelplanner.common.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** XSS 输入校验注解测试。 */
class NoHtmlValidatorTest {

    /** 测试用表单。 */
    record Form(@NoHtml String nickname, @NoHtml String bio) {
    }

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void plainTextPasses() {
        assertTrue(validator.validate(new Form("旅行者小王", "喜欢山水，3<5 也可以写")).isEmpty());
        assertTrue(validator.validate(new Form(null, "")).isEmpty());
    }

    @Test
    void htmlTagsAndScriptsAreRejected() {
        assertFalse(validator.validate(new Form("<script>alert(1)</script>", null)).isEmpty());
        assertFalse(validator.validate(new Form(null, "<img src=x onerror=alert(1)>")).isEmpty());
        assertFalse(validator.validate(new Form("javascript:alert(1)", null)).isEmpty());
        assertFalse(validator.validate(new Form("hello", "x onmouseover=alert(1)")).isEmpty());
        assertFalse(validator.validate(new Form("x", "<a href=\"javascript:alert(1)\">click</a>")).isEmpty());
        Set<ConstraintViolation<Form>> violations = validator.validate(new Form("<b>", "<div/>"));
        assertEquals(2, violations.size());
        assertTrue(violations.stream().allMatch(item -> item.getMessage().contains("HTML")));
    }
}
