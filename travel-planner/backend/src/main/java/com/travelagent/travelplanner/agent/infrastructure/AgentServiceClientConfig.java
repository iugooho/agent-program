package com.travelagent.travelplanner.agent.infrastructure;

import java.time.Duration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.common.security.OutboundUrlPolicy;
import com.travelagent.travelplanner.config.AgentServiceProperties;
import com.travelagent.travelplanner.config.InternalTokenFilter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 智能体服务的客户端装配：一个带超时的 {@link RestClient}，不引入任何重试框架。
 *
 * <p>超时刻意偏短（连接 2s / 读 12s）：这是"起 run"这类控制面调用，必须快速失败，
 * 真正的长任务靠 Python 侧的事件流与 complete 回调，不靠一个挂着不动的 HTTP 连接。</p>
 */
@Configuration
@EnableConfigurationProperties(AgentServiceProperties.class)
public class AgentServiceClientConfig {

    /**
     * 指向 agent-service 的 HTTP 客户端。
     *
     * @param properties 连接参数
     * @return 带超时与内部令牌头的客户端
     */
    @Bean
    public RestClient agentServiceRestClient(
            AgentServiceProperties properties,
            @Value("${app.security.outbound.allow-loopback:false}") boolean allowLoopback) {
        OutboundUrlPolicy.requireSafeHttpUrl(properties.baseUrl(), allowLoopback);
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.connectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(properties.readTimeoutMs()));
        return RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(factory)
                .defaultHeader("X-Internal-Token", properties.internalToken())
                .defaultHeader("Content-Type", "application/json")
                .build();
    }

    /**
     * 内部接口令牌过滤器，只装配在完整应用上下文里。
     *
     * <p>声明成 bean 而不是给类加 {@code @Component}：组件扫描让每个 WebMvc 切片都被迫提供
     * {@link AgentServiceProperties}，切片测试会集体起不来。</p>
     *
     * @param properties 连接参数（含内部令牌）
     * @param objectMapper JSON 序列化器，用于输出统一响应体
     * @return 令牌过滤器
     */
    @Bean
    public InternalTokenFilter internalTokenFilter(AgentServiceProperties properties, ObjectMapper objectMapper) {
        return new InternalTokenFilter(properties, objectMapper);
    }
}
