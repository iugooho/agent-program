package com.travelagent.travelplanner.config;

import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import jakarta.annotation.PreDestroy;

/**
 * WebSocket(STOMP) 配置：前端订阅 /topic/trips/{tripId} 接收行程实时进度，大屏订阅 /topic/stats/realtime 接统计快照。
 *
 * <p>握手阶段用 {@link StompHandshakeAuthInterceptor} 校验 JWT（token 放查询参数），
 * 匿名连接建立不起来；订阅阶段再用 {@link StompSubscriptionAuthInterceptor} 限制后台统计主题只有管理员能看。
 * 来源白名单由 {@code app.ws.allowed-origins} 配置，默认 {@code *}：
 * 因为身份已经由 JWT 把关，放开来源只是让人用局域网 IP 或反向代理地址也能连上大屏；
 * 接到正式域名后可以收紧成具体地址。</p>
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final StompHandshakeAuthInterceptor handshakeAuthInterceptor;
    private final StompSubscriptionAuthInterceptor subscriptionAuthInterceptor;
    private final StompSubscriptionCounter subscriptionCounter;

    /** 允许握手的来源，来自 app.ws.allowed-origins，逗号分隔。 */
    private final String[] allowedOriginPatterns;

    /** 心跳专用调度器：和 @Scheduled 的业务调度器分开，谁也别堵谁。 */
    private final ThreadPoolTaskScheduler heartbeatScheduler = createHeartbeatScheduler();

    /**
     * 创建配置。
     *
     * @param handshakeAuthInterceptor 握手鉴权拦截器
     * @param subscriptionAuthInterceptor 订阅授权拦截器
     * @param subscriptionCounter 订阅计数器
     * @param allowedOrigins 允许的来源，逗号分隔，默认 *
     */
    public WebSocketConfig(StompHandshakeAuthInterceptor handshakeAuthInterceptor,
                           StompSubscriptionAuthInterceptor subscriptionAuthInterceptor,
                           StompSubscriptionCounter subscriptionCounter,
                           @Value("${app.ws.allowed-origins:*}") String allowedOrigins) {
        this.handshakeAuthInterceptor = handshakeAuthInterceptor;
        this.subscriptionAuthInterceptor = subscriptionAuthInterceptor;
        this.subscriptionCounter = subscriptionCounter;
        this.allowedOriginPatterns = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toArray(String[]::new);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        // 开心跳（10 秒一次，双向）：之前没有心跳，浏览器以为连着、服务端其实早断了，
        // 大屏就会停在最后一帧不动，看起来像「数据不再更新」。
        registry.enableSimpleBroker("/topic")
                .setTaskScheduler(heartbeatScheduler)
                .setHeartbeatValue(new long[] {10_000, 10_000});
        registry.setApplicationDestinationPrefixes("/app");
    }

    private static ThreadPoolTaskScheduler createHeartbeatScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("ws-heartbeat-");
        scheduler.initialize();
        return scheduler;
    }

    /** 容器关闭时释放心跳线程。 */
    @PreDestroy
    public void shutdownHeartbeatScheduler() {
        heartbeatScheduler.shutdown();
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        // 客户端发上来的帧（CONNECT / SUBSCRIBE / SEND）都经过这里：一个做订阅授权，一个统计订阅数
        registration.interceptors(subscriptionAuthInterceptor, subscriptionCounter);
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // 来源按配置放行：默认 *，这样本机、局域网 IP、反向代理后面都能连上大屏。
        // 身份由握手阶段的 JWT 拦截器把关，来源白名单不是这里的唯一防线。
        registry.addEndpoint("/ws")
                .addInterceptors(handshakeAuthInterceptor)
                .setAllowedOriginPatterns(allowedOriginPatterns);
    }
}
