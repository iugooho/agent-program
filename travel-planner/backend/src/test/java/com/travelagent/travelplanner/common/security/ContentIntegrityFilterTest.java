package com.travelagent.travelplanner.common.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** 请求内容完整性过滤器测试。 */
class ContentIntegrityFilterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String BODY = "{\"name\":\"西湖\"}";

    private MockHttpServletRequest jsonPost() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/trips");
        request.setContentType(MediaType.APPLICATION_JSON_VALUE);
        request.setContent(BODY.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    @Test
    void disabledFilterPassesWithoutDigest() throws Exception {
        ContentIntegrityFilter filter = new ContentIntegrityFilter(false, true, MAPPER);
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(jsonPost(), new MockHttpServletResponse(), chain);
        assertInstanceOf(MockHttpServletRequest.class, chain.getRequest());
    }

    @Test
    void missingDigestIsRejectedWhenRequired() throws Exception {
        ContentIntegrityFilter filter = new ContentIntegrityFilter(true, true, MAPPER);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(jsonPost(), response, chain);
        assertEquals(400, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":1016"));
        assertEquals(null, chain.getRequest());
    }

    @Test
    void missingDigestIsAllowedWhenOptional() throws Exception {
        ContentIntegrityFilter filter = new ContentIntegrityFilter(true, false, MAPPER);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(jsonPost(), response, chain);
        assertEquals(200, response.getStatus());
        assertInstanceOf(CachedBodyHttpServletRequest.class, chain.getRequest());
    }

    @Test
    void mismatchedDigestIsRejected() throws Exception {
        ContentIntegrityFilter filter = new ContentIntegrityFilter(true, true, MAPPER);
        MockHttpServletRequest request = jsonPost();
        request.addHeader(ContentIntegrityFilter.DIGEST_HEADER, "0".repeat(64));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        assertEquals(400, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":1017"));
        assertEquals(null, chain.getRequest());
    }

    @Test
    void matchingDigestPassesAndBodyRemainsReadable() throws Exception {
        ContentIntegrityFilter filter = new ContentIntegrityFilter(true, true, MAPPER);
        MockHttpServletRequest request = jsonPost();
        request.addHeader(
                ContentIntegrityFilter.DIGEST_HEADER,
                ContentIntegrityFilter.sha256Hex(BODY.getBytes(StandardCharsets.UTF_8)).toUpperCase());
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        CachedBodyHttpServletRequest wrapped = assertInstanceOf(CachedBodyHttpServletRequest.class, chain.getRequest());
        assertEquals(BODY, new String(wrapped.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
    }

    @Test
    void getRequestsAndMultipartAreNotChecked() throws Exception {
        ContentIntegrityFilter filter = new ContentIntegrityFilter(true, true, MAPPER);
        MockHttpServletRequest get = new MockHttpServletRequest("GET", "/api/v1/trips");
        get.setContentType(MediaType.APPLICATION_JSON_VALUE);
        MockFilterChain getChain = new MockFilterChain();
        filter.doFilter(get, new MockHttpServletResponse(), getChain);
        assertInstanceOf(MockHttpServletRequest.class, getChain.getRequest());

        MockHttpServletRequest upload = new MockHttpServletRequest("POST", "/api/v1/users/me/avatar");
        upload.setContentType(MediaType.MULTIPART_FORM_DATA_VALUE);
        upload.setContent("binary".getBytes(StandardCharsets.UTF_8));
        MockFilterChain uploadChain = new MockFilterChain();
        filter.doFilter(upload, new MockHttpServletResponse(), uploadChain);
        assertInstanceOf(MockHttpServletRequest.class, uploadChain.getRequest());
    }

    @Test
    void nonApiPathsAreNotChecked() throws Exception {
        ContentIntegrityFilter filter = new ContentIntegrityFilter(true, true, MAPPER);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/events");
        request.setContentType(MediaType.APPLICATION_JSON_VALUE);
        request.setContent(BODY.getBytes(StandardCharsets.UTF_8));
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertInstanceOf(MockHttpServletRequest.class, chain.getRequest());
    }

    @Test
    void oversizedBodyIsRejectedBeforeDigestCheck() throws Exception {
        ContentIntegrityFilter filter = new ContentIntegrityFilter(true, true, 8, MAPPER);
        MockHttpServletRequest request = jsonPost();
        request.addHeader(
                ContentIntegrityFilter.DIGEST_HEADER,
                ContentIntegrityFilter.sha256Hex(BODY.getBytes(StandardCharsets.UTF_8)));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        assertEquals(413, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":1019"));
        assertEquals(null, chain.getRequest());
    }

    @Test
    void encodedOrMatrixApiPathStillRequiresDigest() throws Exception {
        ContentIntegrityFilter filter = new ContentIntegrityFilter(true, true, MAPPER);
        for (String uri : new String[] {"/%61pi/v1/trips", "/api;x=1/v1/trips", "//api/v1/trips"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
            request.setContentType(MediaType.APPLICATION_JSON_VALUE);
            request.setContent(BODY.getBytes(StandardCharsets.UTF_8));
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(request, response, chain);
            assertEquals(400, response.getStatus(), uri);
            assertTrue(response.getContentAsString().contains("\"code\":1016"), uri);
            assertEquals(null, chain.getRequest(), uri);
        }
    }

    @Test
    void sha256HexMatchesKnownVector() {
        assertEquals(
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                ContentIntegrityFilter.sha256Hex("hello".getBytes(StandardCharsets.UTF_8)));
    }
}
