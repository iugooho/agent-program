package com.travelagent.travelplanner.auth.infrastructure.cache;

import com.travelagent.travelplanner.common.online.OnlineUserTracker;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 基于 Redis 的在线登记。
 *
 * <p>键 {@code travel:online:user:<id>} 自带 2 分钟过期，谁不再发请求谁自己消失，不需要额外的清理任务；
 * 关页面和退出登录时会主动删掉这个键，所以正常离开是立刻减人的。</p>
 *
 * <p>去重写入：一个页面上的轮询请求可能一秒好几次，每条都写 Redis 会让认证链路多一倍开销，
 * 所以同一用户 30 秒内只写一次，本地用一个很小的 Map 记着上次写入时间。</p>
 */
@Component
@ConditionalOnProperty(name = "app.auth.redis.enabled", havingValue = "true")
public class RedisOnlineUserTracker implements OnlineUserTracker {

    private static final String PREFIX = "travel:online:user:";

    /** 超过这个时间没有任何操作，就不算在线。 */
    private static final Duration ONLINE_TTL = Duration.ofMinutes(2);

    /** 同一用户两次写 Redis 的最小间隔。 */
    private static final long TOUCH_INTERVAL_MILLIS = 30_000L;

    private final SimpleRedisClient redis;

    private final Map<Long, Long> lastTouchAt = new ConcurrentHashMap<>();

    /**
     * 创建登记器。
     *
     * @param redis Redis 客户端
     */
    public RedisOnlineUserTracker(SimpleRedisClient redis) {
        this.redis = redis;
    }

    @Override
    public void touch(long userId, String username) {
        long now = System.currentTimeMillis();
        Long previous = lastTouchAt.get(userId);
        if (previous != null && now - previous < TOUCH_INTERVAL_MILLIS) {
            return;
        }
        try {
            redis.set(PREFIX + userId, username == null ? "" : username, ONLINE_TTL);
            lastTouchAt.put(userId, now);
            // 用户量很小，顺手把单进程内不再活跃的旧条目清掉，避免 Map 无限增长
            if (lastTouchAt.size() > 1000) {
                lastTouchAt.entrySet().removeIf(entry -> now - entry.getValue() > ONLINE_TTL.toMillis());
            }
        } catch (RuntimeException exception) {
            // 在线人数只是展示用，Redis 抖动时不能把请求拦下来
            lastTouchAt.remove(userId);
        }
    }

    @Override
    public int count() {
        try {
            return redis.countKeys(PREFIX + "*");
        } catch (RuntimeException exception) {
            return 0;
        }
    }

    @Override
    public void markOffline(long userId) {
        // 先清本地节流记录，否则刚下线的人下次请求会命中 30 秒缓存，白等一轮不上线
        lastTouchAt.remove(userId);
        try {
            redis.delete(PREFIX + userId);
        } catch (RuntimeException exception) {
            // 删不掉就让它自然过期，不影响任何请求
        }
    }
}
