package com.travelagent.travelplanner.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelagent.travelplanner.auth.application.AccessTokenClaims;
import com.travelagent.travelplanner.auth.application.AuthToken;
import com.travelagent.travelplanner.auth.application.RefreshTokenClaims;
import com.travelagent.travelplanner.auth.application.TokenService;
import com.travelagent.travelplanner.auth.domain.UserAccount;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * WebSocket 握手鉴权测试：没 token 不让连、token 不对不让连、token 对了才放行。
 */
class StompHandshakeAuthInterceptorTest {

    private static final String VALID_TOKEN = "valid-token";

    private static final long USER_ID = 7L;

    @Test
    void rejectsHandshakeWithoutToken() {
        StompHandshakeAuthInterceptor interceptor = new StompHandshakeAuthInterceptor(new StubTokenService(), true);
        Map<String, Object> attributes = new HashMap<>();
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.beforeHandshake(
                request(null), new ServletServerHttpResponse(response), null, attributes);

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
    }

    @Test
    void rejectsHandshakeWithInvalidToken() {
        StompHandshakeAuthInterceptor interceptor = new StompHandshakeAuthInterceptor(new StubTokenService(), true);
        Map<String, Object> attributes = new HashMap<>();
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.beforeHandshake(
                request("expired-token"), new ServletServerHttpResponse(response), null, attributes);

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        assertThat(attributes).doesNotContainKey(StompHandshakeAuthInterceptor.USER_ID_ATTRIBUTE);
    }

    @Test
    void acceptsHandshakeWithValidTokenAndStoresUserId() {
        StompHandshakeAuthInterceptor interceptor = new StompHandshakeAuthInterceptor(new StubTokenService(), true);
        Map<String, Object> attributes = new HashMap<>();
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.beforeHandshake(
                request(VALID_TOKEN), new ServletServerHttpResponse(response), null, attributes);

        assertThat(allowed).isTrue();
        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
        assertThat(attributes).containsEntry(StompHandshakeAuthInterceptor.USER_ID_ATTRIBUTE, USER_ID);
        assertThat(attributes).containsEntry(StompHandshakeAuthInterceptor.USER_ROLE_ATTRIBUTE, "ADMIN");
    }

    @Test
    void allowsHandshakeWhenAuthDisabled() {
        StompHandshakeAuthInterceptor interceptor = new StompHandshakeAuthInterceptor(new StubTokenService(), false);
        Map<String, Object> attributes = new HashMap<>();

        boolean allowed = interceptor.beforeHandshake(
                request(null), new ServletServerHttpResponse(new MockHttpServletResponse()), null, attributes);

        assertThat(allowed).isTrue();
    }

    private static ServletServerHttpRequest request(String token) {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest(HttpMethod.GET.name(), "/ws");
        if (token != null) {
            servletRequest.setQueryString("token=" + token);
        }
        return new ServletServerHttpRequest(servletRequest);
    }

    /** 只认一个固定 token 的假令牌服务，避免测试依赖真实 JWT 配置。 */
    private static final class StubTokenService implements TokenService {

        @Override
        public AuthToken issue(UserAccount user) {
            throw new UnsupportedOperationException("测试不需要签发");
        }

        @Override
        public AccessTokenClaims validateAccessToken(String token) {
            if (!VALID_TOKEN.equals(token)) {
                throw new IllegalArgumentException("token 无效");
            }
            return new AccessTokenClaims(USER_ID, "admin", "ADMIN", "session-1", "token-1",
                    Instant.now().plusSeconds(60));
        }

        @Override
        public RefreshTokenClaims validateRefreshToken(String token) {
            throw new UnsupportedOperationException("测试不需要刷新");
        }

        @Override
        public Duration refreshTokenLifetime() {
            return Duration.ofHours(1);
        }
    }
}
