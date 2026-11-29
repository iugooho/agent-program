package com.travelagent.travelplanner.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 智能体服务（Python agent-service）的连接参数。
 *
 * <p>只放连接参数与超时，不放任何业务规则。生产环境的 token 必须来自环境变量，
 * 默认值仅用于本地联调，与 agent-service 的 {@code .env.example} 保持一致。</p>
 */
@ConfigurationProperties(prefix = "app.agent")
public record AgentServiceProperties(
        String baseUrl,
        String internalToken,
        int connectTimeoutMs,
        int readTimeoutMs) {

    /**
     * 构造默认值，避免本地漏配时启动即崩。
     */
    public AgentServiceProperties {
        baseUrl = (baseUrl == null || baseUrl.isBlank()) ? "http://127.0.0.1:8100" : baseUrl;
        internalToken = (internalToken == null || internalToken.isBlank()) ? "dev-internal-token" : internalToken;
        connectTimeoutMs = connectTimeoutMs <= 0 ? 2000 : connectTimeoutMs;
        readTimeoutMs = readTimeoutMs <= 0 ? 12000 : readTimeoutMs;
    }
}
