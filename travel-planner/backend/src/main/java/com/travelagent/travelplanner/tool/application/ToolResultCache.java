package com.travelagent.travelplanner.tool.application;

import com.travelagent.travelplanner.domain.tool.ToolResult;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 工具结果本地缓存。
 *
 * <p>《技术方案》要求外部接口结果按数据类型分级缓存：景点与酒店变化慢，天气与实时价格变化快。
 * 这里只做进程内缓存，不引入 Redis 依赖，理由与 {@code SimpleRedisClient} 一致——项目对
 * Redis 采用"有则用、无则内存"的双实现模式，缓存也沿用同一口径。多实例部署时各实例独立缓存，
 * 对本项目的数据新鲜度要求可以接受。</p>
 *
 * <p>过期条目不会立即删除，命中时返回 {@link CacheEntry#stale()} 标记，由调用方决定是
 * 返回过期数据（降级 {@code STALE_CACHE}）还是丢弃。</p>
 */
@Component
public class ToolResultCache {

    /** 缓存最大条目数，超过后按写入顺序淘汰最早的一条。 */
    private static final int MAX_ENTRIES = 2048;

    private final Map<String, CacheEntry> store = new ConcurrentHashMap<>();

    /**
     * 写入缓存。
     *
     * @param key 缓存键
     * @param value 工具结果
     * @param ttl 有效期
     */
    public void put(String key, ToolResult<?> value, Duration ttl) {
        if (store.size() >= MAX_ENTRIES) {
            store.keySet().stream().findFirst().ifPresent(store::remove);
        }
        store.put(key, new CacheEntry(value, Instant.now().plus(ttl)));
    }

    /**
     * 读取缓存。
     *
     * @param key 缓存键
     * @return 命中的条目，可能已过期
     */
    public Optional<CacheEntry> get(String key) {
        CacheEntry entry = store.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        if (entry.staleBy(Instant.now(), Duration.ofMinutes(30))) {
            store.remove(key);
            return Optional.empty();
        }
        return Optional.of(entry);
    }

    /**
     * 清空缓存，供测试与运维接口使用。
     */
    public void clear() {
        store.clear();
    }

    /**
     * 当前条目数。
     *
     * @return 条目数
     */
    public int size() {
        return store.size();
    }

    /**
     * 一条缓存记录。
     *
     * @param value 工具结果
     * @param expiresAt 过期时刻
     */
    public record CacheEntry(ToolResult<?> value, Instant expiresAt) {

        /**
         * 是否已过期。
         *
         * @return 过期返回 true
         */
        public boolean stale() {
            return Instant.now().isAfter(expiresAt);
        }

        /**
         * 是否已超过可容忍的过期时长，超过后不再返回。
         *
         * @param now 当前时刻
         * @param tolerate 可容忍的过期时长
         * @return 超期返回 true
         */
        boolean staleBy(Instant now, Duration tolerate) {
            return now.isAfter(expiresAt.plus(tolerate));
        }
    }
}
