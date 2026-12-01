package com.travelagent.travelplanner.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 通用幂等和防重放配置。
 *
 * @param idempotency 幂等配置
 * @param replay 防重放配置
 */
@ConfigurationProperties(prefix = "app.security")
public record RequestProtectionProperties(Idempotency idempotency, Replay replay) {

    /**
     * 幂等配置。
     *
     * @param enabled 是否启用
     * @param ttl 成功结果缓存时间
     * @param lockTtl 首次请求处理中的锁时间
     */
    public record Idempotency(boolean enabled, Duration ttl, Duration lockTtl) {
    }

    /**
     * 防重放配置。
     *
     * @param enabled 是否启用
     * @param secret HMAC 共享密钥
     * @param clockSkew 允许的客户端时间偏差
     * @param nonceTtl nonce 去重保留时间
     */
    public record Replay(boolean enabled, String secret, Duration clockSkew, Duration nonceTtl) {
    }
}
