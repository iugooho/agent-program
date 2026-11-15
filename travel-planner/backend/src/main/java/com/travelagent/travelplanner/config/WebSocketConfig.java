package com.travelagent.travelplanner.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * WebSocket(STOMP) 配置：前端订阅 /topic/trips/{tripId} 接收行程实时进度，大屏订阅 /topic/stats/realtime 接统计快照。
 *
 * <p>握手阶段用 {@link StompHandshakeAuthInterceptor} 校验 JWT（token 放查询参数），
 * 匿名连接建立不起来；来源限定在本地的 localhost / 127.0.0.1，上线换成正式域名。</p>
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final StompHandshakeAuthInterceptor handshakeAuthInterceptor;

    /**
     * 创建配置。
     *
     * @param handshakeAuthInterceptor 握手鉴权拦截器
     */
    public WebSocketConfig(StompHandshakeAuthInterceptor handshakeAuthInterceptor) {
        this.handshakeAuthInterceptor = handshakeAuthInterceptor;
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // 本地开发端口可能被 vite 换号，这里放开 localhost / 127.0.0.1 的所有端口
        registry.addEndpoint("/ws")
                .addInterceptors(handshakeAuthInterceptor)
                .setAllowedOriginPatterns("http://localhost:*", "http://127.0.0.1:*");
    }
}
