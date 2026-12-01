package com.travelagent.travelplanner.common.protection;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.auth.infrastructure.cache.SimpleRedisClient;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Redis 环境使用的请求保护存储。 */
@Component
@ConditionalOnProperty(name = "app.auth.redis.enabled", havingValue = "true")
public class RedisRequestProtectionStore implements RequestProtectionStore {

    private static final String PREFIX = "travel:protection:";
    private static final String LOCK_VALUE_PREFIX = "LOCK:";

    private final SimpleRedisClient redis;
    private final ObjectMapper objectMapper;

    /**
     * 创建 Redis 存储。
     *
     * @param redis Redis 客户端
     * @param objectMapper JSON 序列化工具
     */
    public RedisRequestProtectionStore(SimpleRedisClient redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<CachedResponse> findResult(String key) {
        String value = redis.get(PREFIX + "result:" + key);
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(value, CachedResponse.class));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("幂等响应缓存无法解析", exception);
        }
    }

    @Override
    public Optional<String> acquireLock(String key, Duration ttl) {
        String token = UUID.randomUUID().toString();
        boolean acquired = redis.setIfAbsent(
                PREFIX + "lock:" + key, LOCK_VALUE_PREFIX + token, ttl);
        return acquired ? Optional.of(token) : Optional.empty();
    }

    @Override
    public void saveResult(String key, CachedResponse response, Duration ttl) {
        try {
            redis.set(PREFIX + "result:" + key, objectMapper.writeValueAsString(response), ttl);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("幂等响应无法序列化", exception);
        }
    }

    @Override
    public void releaseLock(String key, String token) {
        redis.compareAndDelete(PREFIX + "lock:" + key, LOCK_VALUE_PREFIX + token);
    }

    @Override
    public boolean consumeNonce(String key, Duration ttl) {
        return redis.setIfAbsent(PREFIX + "nonce:" + key, "1", ttl);
    }
}
