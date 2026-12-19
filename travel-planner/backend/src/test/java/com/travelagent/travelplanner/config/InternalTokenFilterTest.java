package com.travelagent.travelplanner.config;

import java.nio.charset.StandardCharsets;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.common.error.ErrorCode;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 内部令牌过滤器：/internal/** 必须带对令牌，其它路径不受影响。
 *
 * <p>这条用例守的是"内部接口不能被浏览器打到"——如果哪天有人把 {@code /internal/**}
 * 从过滤器范围里挪出去，这里会立刻红。</p>
 */
class InternalTokenFilterTest {

    private static final String TOKEN = "test-internal-token";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final InternalTokenFilter filter = new InternalTokenFilter(
            new AgentServiceProperties("http://127.0.0.1:8100", TOKEN, 2000, 12000),
            objectMapper);

    @Test
    @DisplayName("缺令牌时内部接口返回 401，且响应体是统一结构")
    void rejectsInternalRequestWithoutToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/v1/tools/attractions");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        JsonNode body = objectMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.path("code").asInt()).isEqualTo(ErrorCode.UNAUTHENTICATED.code());
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    @DisplayName("令牌不对时同样 401")
    void rejectsWrongToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/v1/tools/attractions");
        request.addHeader("X-Internal-Token", "wrong-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(401);
    }

    @Test
    @DisplayName("令牌正确时放行到下游")
    void passesInternalRequestWithToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/v1/tools/attractions");
        request.addHeader("X-Internal-Token", TOKEN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("非内部路径不需要令牌，直接放行")
    void ignoresPublicPaths() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/health");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("百分号编码、矩阵参数与重复斜杠拼出的内部路径同样要令牌")
    void rejectsDisguisedInternalPaths() throws Exception {
        List<String> variants = List.of(
                "/internal;x=1/v1/tools/attractions",
                "/%69nternal/v1/tools/attractions",
                "//internal/v1/tools/attractions");
        for (String uri : variants) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();

            filter.doFilter(request, response, chain);

            assertThat(response.getStatus()).as(uri).isEqualTo(401);
            assertThat(chain.getRequest()).as(uri).isNull();
        }
    }
}
