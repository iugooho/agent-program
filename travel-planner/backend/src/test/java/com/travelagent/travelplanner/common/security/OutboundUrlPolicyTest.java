package com.travelagent.travelplanner.common.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.travelagent.travelplanner.common.error.BusinessException;
import org.junit.jupiter.api.Test;

/** 出站地址安全策略（SSRF 防护）测试。 */
class OutboundUrlPolicyTest {

    @Test
    void publicHttpsUrlIsAllowed() {
        assertEquals("restapi.amap.com",
                OutboundUrlPolicy.requireSafeHttpUrl("https://restapi.amap.com/v3/geocode/geo").getHost());
    }

    @Test
    void loopbackAndMetadataAreBlocked() {
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://127.0.0.1:8101/v1"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://localhost:8080/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://[::1]/"));
        assertThrows(BusinessException.class,
                () -> OutboundUrlPolicy.requireSafeHttpUrl("http://169.254.169.254/latest/meta-data/"));
        assertThrows(BusinessException.class,
                () -> OutboundUrlPolicy.requireSafeHttpUrl("http://metadata.google.internal/"));
    }

    @Test
    void privateAndSpecialRangesAreBlocked() {
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://10.0.0.5/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://172.16.1.2/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://192.168.1.1/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://0.0.0.0/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://100.64.0.1/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://198.18.0.1/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://[fc00::1]/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://[fe80::1]/"));
    }

    @Test
    void nonHttpSchemesAndUserInfoAreBlocked() {
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("file:///etc/passwd"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("gopher://127.0.0.1:6379/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("ftp://example.com/file"));
        assertThrows(BusinessException.class,
                () -> OutboundUrlPolicy.requireSafeHttpUrl("http://user:pass@example.com/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://example.com@127.0.0.1/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("not a url"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl(""));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl(null));
    }

    @Test
    void numericLoopbackEncodingsAreBlocked() {
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://2130706433/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://0x7f000001/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://0177.0.0.1/"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://127.1/"));
    }

    @Test
    void loopbackAllowedOnlyWhenExplicitlyEnabled() {
        assertEquals("127.0.0.1", OutboundUrlPolicy
                .requireSafeHttpUrl("http://127.0.0.1:8101/v1", true).getHost());
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://127.0.0.1:8101/v1"));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://169.254.169.254/", true));
        assertThrows(BusinessException.class, () -> OutboundUrlPolicy.requireSafeHttpUrl("http://10.0.0.5/", true));
    }
}
