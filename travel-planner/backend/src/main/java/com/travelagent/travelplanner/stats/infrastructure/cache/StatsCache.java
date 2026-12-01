package com.travelagent.travelplanner.stats.infrastructure.cache;

import com.travelagent.travelplanner.auth.infrastructure.cache.SimpleRedisClient;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 统计缓存与聚合锁。
 *
 * <p>Redis 未启用（本地跑单测、没装 Redis）时自动退化为直读数据库，所有方法都不会抛异常，
 * 保证大屏在缺 Redis 的环境里仍然可用。</p>
 */
@Component
public class StatsCache {

    private static final Logger log = LoggerFactory.getLogger(StatsCache.class);

    /** Redis 抖动后的熔断窗口：这段时间内读服务直接用本地快照，不再打 Redis 和数据库。 */
    private static final long UNAVAILABLE_COOLDOWN_MILLIS = 15_000L;

    private final ObjectProvider<SimpleRedisClient> redisProvider;
    private final Duration cacheTtl;
    private final Duration lockTtl;
    private final String instanceId;

    /** 熔断截止时间戳，0 表示 Redis 当前可用。 */
    private volatile long unavailableUntilMillis;

    /**
     * 创建缓存组件。
     *
     * @param redisProvider Redis 客户端，未启用时为空
     * @param cacheTtl 缓存有效期
     * @param lockTtl 聚合锁有效期
     */
    public StatsCache(
            ObjectProvider<SimpleRedisClient> redisProvider,
            @Value("${app.stats.cache-ttl:60s}") Duration cacheTtl,
            @Value("${app.stats.lock-ttl:5m}") Duration lockTtl) {
        this.redisProvider = redisProvider;
        this.cacheTtl = cacheTtl;
        this.lockTtl = lockTtl;
        this.instanceId = Long.toHexString(System.nanoTime()) + "-" + ProcessHandle.current().pid();
    }

    /**
     * 读取缓存原文。
     *
     * @param key 缓存键
     * @return JSON 原文，未命中或 Redis 不可用时返回 null
     */
    public String getRaw(String key) {
        SimpleRedisClient client = client();
        if (client == null) {
            return null;
        }
        try {
            String value = client.get(key);
            markAvailable();
            return value;
        } catch (RuntimeException exception) {
            markUnavailable();
            log.warn("读取统计缓存失败，key={}，原因={}", key, exception.getMessage());
            return null;
        }
    }

    /**
     * 写入缓存。
     *
     * @param key 缓存键
     * @param value JSON 原文
     */
    public void putRaw(String key, String value) {
        putRaw(key, value, cacheTtl);
    }

    /**
     * 按指定有效期写入缓存。
     *
     * @param key 缓存键
     * @param value JSON 原文
     * @param ttl 本条缓存的有效期
     */
    public void putRaw(String key, String value, Duration ttl) {
        SimpleRedisClient client = client();
        if (client == null || value == null) {
            return;
        }
        try {
            client.set(key, value, ttl);
        } catch (RuntimeException exception) {
            markUnavailable();
            log.warn("写入统计缓存失败，key={}，原因={}", key, exception.getMessage());
        }
    }

    /**
     * 抢占聚合锁，多实例部署时只有一个节点执行聚合。
     *
     * @param key 锁键
     * @return true 表示抢到锁；Redis 不可用时返回 true，退化为单机串行
     */
    public boolean tryLock(String key) {
        return tryLock(key, lockTtl);
    }

    /**
     * 按指定有效期抢占锁，短任务用短锁，避免进程挂掉后锁还压着。
     *
     * @param key 锁键
     * @param ttl 锁的有效期
     * @return true 表示抢到锁；Redis 不可用时返回 true
     */
    public boolean tryLock(String key, Duration ttl) {
        SimpleRedisClient client = client();
        if (client == null) {
            return true;
        }
        try {
            boolean locked = client.setIfAbsent(key, instanceId, ttl);
            markAvailable();
            return locked;
        } catch (RuntimeException exception) {
            markUnavailable();
            log.warn("抢占统计锁失败，key={}，原因={}", key, exception.getMessage());
            return true;
        }
    }

    /**
     * 释放聚合锁，只删除自己持有的那一把。
     *
     * @param key 锁键
     */
    public void unlock(String key) {
        SimpleRedisClient client = client();
        if (client == null) {
            return;
        }
        try {
            client.compareAndDelete(key, instanceId);
        } catch (RuntimeException exception) {
            markUnavailable();
            log.warn("释放统计聚合锁失败，key={}，原因={}", key, exception.getMessage());
        }
    }

    /**
     * Redis 当前是否可用：连续失败后的 15 秒内返回 false，调用方据此改用本地快照，
     * 避免 Redis 一抖动就把读流量全部压到数据库上。
     *
     * @return true 表示还能正常读写 Redis
     */
    public boolean isAvailable() {
        return System.currentTimeMillis() >= unavailableUntilMillis;
    }

    private void markUnavailable() {
        unavailableUntilMillis = System.currentTimeMillis() + UNAVAILABLE_COOLDOWN_MILLIS;
    }

    private void markAvailable() {
        unavailableUntilMillis = 0L;
    }

    private SimpleRedisClient client() {
        return redisProvider.getIfAvailable();
    }
}
