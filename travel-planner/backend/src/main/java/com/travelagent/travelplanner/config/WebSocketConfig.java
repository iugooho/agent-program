package com.travelagent.travelplanner.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * WebSocket(STOMP) 配置：前端订阅 /topic/trips/{tripId} 接收行程实时进度，大屏订阅 /topic/stats/realtime 接统计快照。
 *
 * <p>握手阶段用 {@link StompHandshakeAuthInterceptor} 校验 JWT（token 放查询参数），
 * 匿名连接建立不起来；订阅阶段再用 {@link StompSubscriptionAuthInterceptor} 限制后台统计主题只有管理员能看。
 * 来源限定在本地的 localhost / 127.0.0.1，上线换成正式域名。</p>
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final StompHandshakeAuthInterceptor handshakeAuthInterceptor;
    private final StompSubscriptionAuthInterceptor subscriptionAuthInterceptor;

    /**
     * 创建配置。
     *
     * @param handshakeAuthInterceptor 握手鉴权拦截器
     * @param subscriptionAuthInterceptor 订阅授权拦截器
     */
    public WebSocketConfig(StompHandshakeAuthInterceptor handshakeAuthInterceptor,
                           StompSubscriptionAuthInterceptor subscriptionAuthInterceptor) {
        this.handshakeAuthInterceptor = handshakeAuthInterceptor;
        this.subscriptionAuthInterceptor = subscriptionAuthInterceptor;
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        // 客户端发上来的帧（CONNECT / SUBSCRIBE / SEND）都经过这里，订阅级授权挂在这条链路
        registration.interceptors(subscriptionAuthInterceptor);
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // 本地开发端口可能被 vite 换号，这里放开 localhost / 127.0.0.1 的所有端口
        registry.addEndpoint("/ws")
                .addInterceptors(handshakeAuthInterceptor)
                .setAllowedOriginPatterns("http://localhost:*", "http://127.0.0.1:*");
    }
}
