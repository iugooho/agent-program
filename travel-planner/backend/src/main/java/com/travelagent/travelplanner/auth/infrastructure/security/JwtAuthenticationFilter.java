package com.travelagent.travelplanner.auth.infrastructure.security;

import com.travelagent.travelplanner.auth.application.AccessTokenClaims;
import com.travelagent.travelplanner.auth.application.TokenService;
import com.travelagent.travelplanner.auth.domain.SessionRevocationStore;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.online.OnlineUserTracker;
import com.travelagent.travelplanner.rbac.application.RbacAuthorizationCache;
import com.travelagent.travelplanner.rbac.domain.EffectiveAuthorization;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 从 Authorization: Bearer 请求头恢复登录态。 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    private static final String BEARER_PREFIX = "Bearer ";

    private final TokenService tokenService;
    private final SessionRevocationStore sessionRevocationStore;
    private final RbacAuthorizationCache authorizationCache;
    private final ObjectProvider<OnlineUserTracker> onlineUserTrackerProvider;

    /**
     * 创建 JWT 过滤器。
     *
     * @param tokenService 令牌服务
     * @param sessionRevocationStore 会话撤销存储
     * @param authorizationCache RBAC 授权缓存
     * @param onlineUserTrackerProvider 在线用户登记，切片测试里可能没有
     */
    public JwtAuthenticationFilter(
            TokenService tokenService,
            SessionRevocationStore sessionRevocationStore,
            RbacAuthorizationCache authorizationCache,
            ObjectProvider<OnlineUserTracker> onlineUserTrackerProvider) {
        this.tokenService = tokenService;
        this.sessionRevocationStore = sessionRevocationStore;
        this.authorizationCache = authorizationCache;
        this.onlineUserTrackerProvider = onlineUserTrackerProvider;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization != null
                && authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            authenticate(authorization.substring(BEARER_PREFIX.length()).strip());
        }
        filterChain.doFilter(request, response);
    }

    private void authenticate(String token) {
        try {
            AccessTokenClaims claims = tokenService.validateAccessToken(token);
            if (sessionRevocationStore.isRevoked(claims.sessionId())) {
                return;
            }
            EffectiveAuthorization authorization =
                    authorizationCache.load(claims.userId());
            String primaryRole = primaryRole(authorization.roles());
            AuthenticatedUser principal = new AuthenticatedUser(
                    claims.userId(),
                    claims.username(),
                    primaryRole,
                    claims.sessionId(),
                    authorization.roles(),
                    authorization.permissions());
            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                    principal,
                    null,
                    authorities(authorization));
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);
            // 每来一次带令牌的请求打一次卡：大屏「当前在线」看的是这个，不是 last_login_time
            touchOnline(claims);
        } catch (BusinessException exception) {
            SecurityContextHolder.clearContext();
        }
    }

    /**
     * 登记在线用户，失败只记日志。
     *
     * <p>在线数字是给人看的，Redis 抖动时不能把它变成 500 把正常请求也拦掉。</p>
     *
     * @param claims 令牌声明
     */
    private void touchOnline(AccessTokenClaims claims) {
        OnlineUserTracker tracker = onlineUserTrackerProvider.getIfAvailable();
        if (tracker == null) {
            return;
        }
        try {
            tracker.touch(claims.userId(), claims.username());
        } catch (RuntimeException exception) {
            log.warn("在线打点失败，本次跳过：{}", exception.getMessage());
        }
    }

    private List<SimpleGrantedAuthority> authorities(EffectiveAuthorization authorization) {
        Set<String> values = new LinkedHashSet<>();
        authorization.roles().stream()
                .map(role -> "ROLE_" + role)
                .forEach(values::add);
        values.addAll(authorization.permissions());
        List<SimpleGrantedAuthority> authorities = new ArrayList<>();
        values.forEach(value -> authorities.add(new SimpleGrantedAuthority(value)));
        return List.copyOf(authorities);
    }

    private String primaryRole(List<String> roles) {
        if (roles.contains("SUPER_ADMIN")) {
            return "SUPER_ADMIN";
        }
        if (roles.contains("ADMIN")) {
            return "ADMIN";
        }
        if (roles.contains("USER")) {
            return "USER";
        }
        return roles.isEmpty() ? "UNASSIGNED" : roles.getFirst();
    }
}
