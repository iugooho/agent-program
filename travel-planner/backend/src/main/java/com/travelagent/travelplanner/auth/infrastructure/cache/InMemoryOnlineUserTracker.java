package com.travelagent.travelplanner.auth.infrastructure.cache;

import com.travelagent.travelplanner.common.online.OnlineUserTracker;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Redis 关闭时的在线登记：单进程内存实现，重启即清空，多实例之间也不共享。
 *
 * <p>只用于本地开发（{@code app.auth.redis.enabled=false}），大屏上的数字只代表这个进程看到的用户。</p>
 */
@Component
@ConditionalOnProperty(name = "app.auth.redis.enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryOnlineUserTracker implements OnlineUserTracker {

    private static final long ONLINE_TTL_MILLIS = 2L * 60L * 1000L;

    private final Map<Long, Long> onlineUntil = new ConcurrentHashMap<>();

    @Override
    public void touch(long userId, String username) {
        long now = System.currentTimeMillis();
        onlineUntil.put(userId, now + ONLINE_TTL_MILLIS);
        if (onlineUntil.size() > 1000) {
            onlineUntil.entrySet().removeIf(entry -> entry.getValue() < now);
        }
    }

    @Override
    public void markOffline(long userId) {
        onlineUntil.remove(userId);
    }

    @Override
    public int count() {
        long now = System.currentTimeMillis();
        onlineUntil.entrySet().removeIf(entry -> entry.getValue() < now);
        return onlineUntil.size();
    }
}
