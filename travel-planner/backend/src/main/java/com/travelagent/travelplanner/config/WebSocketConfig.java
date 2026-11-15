package com.travelagent.travelplanner.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * WebSocket(STOMP) 配置：前端订阅 /topic/trips/{tripId} 接收实时推送。
 *
 * <p>生产环境请把 setAllowedOriginPatterns 收窄到正式域名，并在握手阶段校验 JWT。</p>
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // 本地开发端口可能被 vite 换号，这里放开 localhost / 127.0.0.1 的所有端口
        registry.addEndpoint("/ws").setAllowedOriginPatterns(
                "http://localhost:*", "http://127.0.0.1:*");
    }
}
