package com.travelagent.travelplanner.config;

import com.travelagent.travelplanner.auth.application.AccessTokenClaims;
import com.travelagent.travelplanner.auth.application.TokenService;
import com.travelagent.travelplanner.auth.domain.SessionRevocationStore;
import com.travelagent.travelplanner.rbac.application.RbacAuthorizationCache;
import com.travelagent.travelplanner.rbac.domain.EffectiveAuthorization;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * WebSocket 握手鉴权。
 *
 * <p>浏览器的 WebSocket API 不能带 Authorization 头，所以大屏连接时把 accessToken 放在
 * {@code /ws?token=xxx} 的查询参数里，这里校验通过才放行握手。校验不过直接回 401，连接建立不起来。</p>
 */
@Component
public class StompHandshakeAuthInterceptor implements HandshakeInterceptor {

    private static final Logger log = LoggerFactory.getLogger(StompHandshakeAuthInterceptor.class);

    /** 放进行程推送会话属性里的键，后续订阅校验可以直接读。 */
    public static final String USER_ID_ATTRIBUTE = "wsUserId";

    /** 登录用户的主角色，订阅级授权用它判断能不能看后台统计主题。 */
    public static final String USER_ROLE_ATTRIBUTE = "wsUserRole";

    private final TokenService tokenService;
    private final SessionRevocationStore sessionRevocationStore;
    private final RbacAuthorizationCache authorizationCache;
    private final boolean authEnabled;

    /**
     * 创建拦截器。
     *
     * @param tokenService JWT 校验服务
     * @param sessionRevocationStore 会话撤销存储，已撤销的会话不允许再建长连接
     * @param authorizationCache RBAC 授权缓存，用来取登录用户的主角色
     * @param authEnabled 是否开启握手鉴权，本地调试或者联调阶段可以关掉
     */
    public StompHandshakeAuthInterceptor(TokenService tokenService,
                                         SessionRevocationStore sessionRevocationStore,
                                         RbacAuthorizationCache authorizationCache,
                                         @Value("${app.ws.auth-enabled:true}") boolean authEnabled) {
        this.tokenService = tokenService;
        this.sessionRevocationStore = sessionRevocationStore;
        this.authorizationCache = authorizationCache;
        this.authEnabled = authEnabled;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        if (!authEnabled) {
            return true;
        }
        String token = tokenParameter(request);
        if (token == null) {
            log.warn("WebSocket 握手被拒：缺少 token 参数");
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        try {
            AccessTokenClaims claims = tokenService.validateAccessToken(token);
            if (sessionRevocationStore.isRevoked(claims.sessionId())) {
                log.warn("WebSocket 握手被拒：会话已撤销");
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }
            EffectiveAuthorization authorization = authorizationCache.load(claims.userId());
            attributes.put(USER_ID_ATTRIBUTE, claims.userId());
            attributes.put(USER_ROLE_ATTRIBUTE, primaryRole(authorization.roles()));
            return true;
        } catch (RuntimeException exception) {
            log.warn("WebSocket 握手被拒：token 无效（{}）", exception.getMessage());
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // 握手已经完成，这里没有需要清理的状态
    }

    /**
     * 取用户的主角色，与 REST 侧 {@code JwtAuthenticationFilter} 的口径保持一致。
     *
     * @param roles 用户生效的角色编码
     * @return 主角色编码；没有任何角色时返回 UNASSIGNED
     */
    private static String primaryRole(List<String> roles) {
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

    private static String tokenParameter(ServerHttpRequest request) {
        Map<String, List<String>> params = UriComponentsBuilder.fromUri(request.getURI())
                .build()
                .getQueryParams();
        String token = params.getOrDefault("token", List.of()).stream()
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
        return token == null || token.isBlank() ? null : token;
    }
}
