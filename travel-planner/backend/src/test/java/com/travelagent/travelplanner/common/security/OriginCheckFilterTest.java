package com.travelagent.travelplanner.common.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** 写请求来源校验（CSRF 纵深防御）测试。 */
class OriginCheckFilterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ALLOWED = "http://localhost:5173, https://app.example.com/";

    private OriginCheckFilter filter() {
        return new OriginCheckFilter(true, ALLOWED, MAPPER);
    }

    private MockHttpServletRequest post(String origin) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/trips");
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        return request;
    }

    @Test
    void allowedCorsOriginPasses() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter().doFilter(post("http://localhost:5173"), response, chain);
        assertEquals(200, response.getStatus());
        assertInstanceOf(MockHttpServletRequest.class, chain.getRequest());
    }

    @Test
    void disallowedOriginIsRejected() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter().doFilter(post("https://evil.example"), response, chain);
        assertEquals(403, response.getStatus());
        assertTrue(response.getContentAsString().contains("403"));
        assertNull(chain.getRequest());
    }

    @Test
    void nullOriginIsRejected() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter().doFilter(post("null"), response, chain);
        assertEquals(403, response.getStatus());
        assertNull(chain.getRequest());
    }

    @Test
    void sameOriginRequestPasses() throws Exception {
        MockHttpServletRequest request = post("https://travel.example.com");
        request.setScheme("https");
        request.addHeader("Host", "travel.example.com");
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter().doFilter(request, response, chain);
        assertEquals(200, response.getStatus());
    }

    @Test
    void missingOriginPasses() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter().doFilter(post(null), response, chain);
        assertEquals(200, response.getStatus());
    }

    @Test
    void refererIsCheckedWhenOriginMissing() throws Exception {
        MockHttpServletRequest bad = post(null);
        bad.addHeader("Referer", "https://evil.example/page");
        MockFilterChain badChain = new MockFilterChain();
        MockHttpServletResponse badResponse = new MockHttpServletResponse();
        filter().doFilter(bad, badResponse, badChain);
        assertEquals(403, badResponse.getStatus());

        MockHttpServletRequest good = post(null);
        good.addHeader("Referer", "http://localhost:5173/trips/1");
        MockFilterChain goodChain = new MockFilterChain();
        MockHttpServletResponse goodResponse = new MockHttpServletResponse();
        filter().doFilter(good, goodResponse, goodChain);
        assertEquals(200, goodResponse.getStatus());
    }

    @Test
    void sameOriginThroughTlsTerminatingProxyPasses() throws Exception {
        MockHttpServletRequest request = post("https://travel.example.com");
        request.setScheme("http");
        request.addHeader("Host", "travel.example.com");
        request.addHeader("X-Forwarded-Proto", "https");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter().doFilter(request, response, chain);
        assertEquals(200, response.getStatus());
        assertInstanceOf(MockHttpServletRequest.class, chain.getRequest());
    }

    @Test
    void encodedOrMatrixApiPathStillChecksOrigin() throws Exception {
        for (String uri : new String[] {"/%61pi/v1/trips", "/api;x=1/v1/trips", "//api/v1/trips"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
            request.addHeader("Origin", "https://evil.example");
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            filter().doFilter(request, response, chain);
            assertEquals(403, response.getStatus(), uri);
            assertNull(chain.getRequest(), uri);
        }
    }

    @Test
    void getRequestsAreNotCheckedAndDisabledFilterPasses() throws Exception {
        MockHttpServletRequest get = new MockHttpServletRequest("GET", "/api/v1/trips");
        get.addHeader("Origin", "https://evil.example");
        MockFilterChain getChain = new MockFilterChain();
        filter().doFilter(get, new MockHttpServletResponse(), getChain);
        assertInstanceOf(MockHttpServletRequest.class, getChain.getRequest());

        OriginCheckFilter disabled = new OriginCheckFilter(false, ALLOWED, MAPPER);
        MockFilterChain chain = new MockFilterChain();
        disabled.doFilter(post("https://evil.example"), new MockHttpServletResponse(), chain);
        assertInstanceOf(MockHttpServletRequest.class, chain.getRequest());
    }
}
