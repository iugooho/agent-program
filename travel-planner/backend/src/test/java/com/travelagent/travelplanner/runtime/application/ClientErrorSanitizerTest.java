package com.travelagent.travelplanner.runtime.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelagent.travelplanner.runtime.api.ClientErrorRequest;
import com.travelagent.travelplanner.runtime.domain.ClientErrorReport;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 前端错误清洗规则测试。
 *
 * <p>这几条规则的目的只有一个：令牌不进日志与数据库。所以每条断言都是「原始文本消失了」，
 * 而不是「文本变得好看了」。</p>
 */
class ClientErrorSanitizerTest {

    private static ClientErrorRequest request(String message, String route, String stack) {
        return new ClientErrorRequest("runtime", message, null, stack, route, 12, 34, "2026-12-08T10:00:00Z");
    }

    @Test
    @DisplayName("查询串里的令牌被打码")
    void masksQuerySecrets() {
        String cleaned = ClientErrorSanitizer.clean(
                "加载失败 /api/v1/export?token=abc123&page=2");

        assertThat(cleaned).doesNotContain("abc123");
        assertThat(cleaned).contains("token=***").contains("page=2");
    }

    @Test
    @DisplayName("Bearer 头与 JWT 都不留原文")
    void masksBearerAndJwt() {
        String jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.c2lnbmF0dXJlLXZhbHVl";
        String cleaned = ClientErrorSanitizer.clean("fetch failed, Authorization: Bearer " + jwt);

        assertThat(cleaned).doesNotContain("eyJhbGciOiJIUzI1NiJ9");
        assertThat(cleaned).doesNotContain("c2lnbmF0dXJlLXZhbHVl");
        assertThat(cleaned).contains("***");
    }

    @Test
    @DisplayName("超长字段按列宽截断，不是把整段塞进库")
    void truncatesLongFields() {
        ClientErrorReport report = ClientErrorSanitizer.sanitize(
                request("x".repeat(900), "/search?" + "z".repeat(400), "y".repeat(9000)), 7L);

        assertThat(report.message()).hasSize(500);
        assertThat(report.route()).hasSize(200);
        assertThat(report.stack()).hasSize(4000);
        assertThat(report.userId()).isEqualTo(7L);
    }

    @Test
    @DisplayName("换行保留、其他控制字符去掉，日志不会被伪造的多行内容打乱")
    void keepsNewlinesOnly() {
        ClientErrorReport report = ClientErrorSanitizer.sanitize(
                request("第一行\n第二行\u0000\u0007", "", ""), 1L);

        assertThat(report.message()).isEqualTo("第一行\n第二行");
        assertThat(report.line()).isEqualTo(12);
        assertThat(report.column()).isEqualTo(34);
    }

    @Test
    @DisplayName("行列为 0 时落库为 null，避免统计里冒出一堆第 0 行")
    void dropsZeroPositions() {
        ClientErrorReport report = ClientErrorSanitizer.sanitize(
                new ClientErrorRequest("manual", "boom", "", "", "", 0, 0, ""), 1L);

        assertThat(report.line()).isNull();
        assertThat(report.column()).isNull();
    }
}
