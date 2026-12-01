package com.travelagent.travelplanner.common.protection;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.travelagent.travelplanner.config.RequestProtectionProperties;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 防重放签名、时间窗和 nonce 校验测试。 */
class ReplayProtectionServiceTest {

    private static final String SECRET = "test-replay-secret";
    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");

    private InMemoryRequestProtectionStore store;
    private ReplayProtectionService service;

    @BeforeEach
    void setUp() {
        store = new InMemoryRequestProtectionStore();
        RequestProtectionProperties properties = new RequestProtectionProperties(
                new RequestProtectionProperties.Idempotency(
                        true, Duration.ofHours(1), Duration.ofSeconds(30)),
                new RequestProtectionProperties.Replay(
                        true, SECRET, Duration.ofMinutes(5), Duration.ofMinutes(10)));
        service = new ReplayProtectionService(
                store, properties, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("合法签名只能使用一次")
    void acceptsValidSignatureOnlyOnce() throws Exception {
        String timestamp = Long.toString(NOW.getEpochSecond());
        String nonce = "nonce-0001";
        String signature = signature(
                "POST\n/api/v1/internal/probe\nadmin\n" + timestamp + "\n" + nonce);

        assertTrue(service.verify(
                "POST", "/api/v1/internal/probe", "admin", timestamp, nonce, signature));
        assertFalse(service.verify(
                "POST", "/api/v1/internal/probe", "admin", timestamp, nonce, signature));
    }

    @Test
    @DisplayName("超出时间窗的请求被拒绝")
    void rejectsStaleTimestamp() throws Exception {
        String timestamp = Long.toString(NOW.minus(Duration.ofMinutes(6)).getEpochSecond());
        String nonce = "nonce-0002";
        String signature = signature(
                "POST\n/api/v1/internal/probe\nadmin\n" + timestamp + "\n" + nonce);

        assertFalse(service.verify(
                "POST", "/api/v1/internal/probe", "admin", timestamp, nonce, signature));
    }

    @Test
    @DisplayName("签名不匹配的请求被拒绝")
    void rejectsWrongSignature() {
        String timestamp = Long.toString(NOW.getEpochSecond());

        assertFalse(service.verify(
                "POST",
                "/api/v1/internal/probe",
                "admin",
                timestamp,
                "nonce-0003",
                "00"));
    }

    private String signature(String canonical) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(
                mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
    }
}
