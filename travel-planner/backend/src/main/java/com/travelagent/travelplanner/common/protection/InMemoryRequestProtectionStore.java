package com.travelagent.travelplanner.common.protection;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 单机环境使用的请求保护存储。 */
@Component
@ConditionalOnProperty(name = "app.auth.redis.enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryRequestProtectionStore implements RequestProtectionStore {

    private final ConcurrentMap<String, ExpiringValue<CachedResponse>> results =
            new ConcurrentHashMap<>();
    private final ConcurrentMap<String, ExpiringValue<String>> locks = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Instant> nonces = new ConcurrentHashMap<>();

    @Override
    public Optional<CachedResponse> findResult(String key) {
        ExpiringValue<CachedResponse> value = results.get(key);
        if (value == null) {
            return Optional.empty();
        }
        if (!value.expiresAt().isAfter(Instant.now())) {
            results.remove(key, value);
            return Optional.empty();
        }
        return Optional.of(value.value());
    }

    @Override
    public Optional<String> acquireLock(String key, Duration ttl) {
        Instant now = Instant.now();
        String token = UUID.randomUUID().toString();
        AtomicBoolean acquired = new AtomicBoolean();
        locks.compute(key, (ignored, current) -> {
            if (current == null || !current.expiresAt().isAfter(now)) {
                acquired.set(true);
                return new ExpiringValue<>(token, now.plus(ttl));
            }
            return current;
        });
        return acquired.get() ? Optional.of(token) : Optional.empty();
    }

    @Override
    public void saveResult(String key, CachedResponse response, Duration ttl) {
        results.put(key, new ExpiringValue<>(response, Instant.now().plus(ttl)));
    }

    @Override
    public void releaseLock(String key, String token) {
        locks.computeIfPresent(key, (ignored, current) ->
                current.value().equals(token) ? null : current);
    }

    @Override
    public boolean consumeNonce(String key, Duration ttl) {
        Instant now = Instant.now();
        AtomicBoolean consumed = new AtomicBoolean();
        nonces.compute(key, (ignored, expiresAt) -> {
            if (expiresAt == null || !expiresAt.isAfter(now)) {
                consumed.set(true);
                return now.plus(ttl);
            }
            return expiresAt;
        });
        return consumed.get();
    }

    private record ExpiringValue<T>(T value, Instant expiresAt) {
    }
}
