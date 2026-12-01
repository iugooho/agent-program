package com.travelagent.travelplanner.auth.infrastructure.security;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelagent.travelplanner.auth.application.AccessTokenClaims;
import com.travelagent.travelplanner.auth.application.TokenService;
import com.travelagent.travelplanner.auth.domain.SessionRevocationStore;
import com.travelagent.travelplanner.common.online.OnlineUserTracker;
import com.travelagent.travelplanner.rbac.application.RbacAuthorizationCache;
import com.travelagent.travelplanner.rbac.domain.EffectiveAuthorization;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

/** 带令牌请求应登记在线状态，供大屏「当前在线」使用。 */
class JwtAuthenticationFilterTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("有效令牌请求会登记在线用户")
    void validTokenTouchesOnlineTracker() throws Exception {
        TokenService tokenService = mock(TokenService.class);
        SessionRevocationStore revocationStore = mock(SessionRevocationStore.class);
        RbacAuthorizationCache authorizationCache = mock(RbacAuthorizationCache.class);
        OnlineUserTracker onlineUserTracker = mock(OnlineUserTracker.class);
        when(tokenService.validateAccessToken("token-1"))
                .thenReturn(new AccessTokenClaims(7L, "alice", "session-1", "jwt-1",
                        Instant.now().plusSeconds(3600)));
        when(revocationStore.isRevoked("session-1")).thenReturn(false);
        when(authorizationCache.load(7L))
                .thenReturn(new EffectiveAuthorization(List.of("USER"), List.of("trip.read")));

        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(
                tokenService, revocationStore, authorizationCache, onlineUserTracker);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer token-1");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        verify(onlineUserTracker).touch(7L, "alice");
    }
}
