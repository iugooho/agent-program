package com.travelagent.travelplanner.config;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

/**
 * 统计大屏订阅计数：维护「当前有几个会话在看 /topic/stats/**」。
 *
 * <p>为什么不用 {@code SimpUserRegistry}：握手阶段我们没有给会话设置 Principal（token 只放进了
 * 会话属性），Spring 的注册表只登记有 Principal 的用户，{@code getUsers()} 永远是空的。
 * 用它判断「有没有人订阅」，会把推送整段跳过——实测订阅成功却收不到任何帧。</p>
 *
 * <p>这里直接在入站帧上涨落计数：SUBSCRIBE 加一、UNSUBSCRIBE 减一、DISCONNECT 清零。
 * 计数只用于「要不要算快照」这一件事，允许在异常断连时略微偏高，不影响数据正确性。</p>
 */
@Component
public class StompSubscriptionCounter implements ChannelInterceptor {

    /** 统计主题前缀，和大屏订阅、权限拦截器保持一致。 */
    private static final String STATS_TOPIC_PREFIX = "/topic/stats";

    /** 每个会话看几个统计主题。 */
    private final Map<String, Integer> statsSubscriptions = new ConcurrentHashMap<>();

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }
        StompCommand command = accessor.getCommand();
        if (command == null) {
            return message;
        }
        String sessionId = accessor.getSessionId();
        if (sessionId == null) {
            return message;
        }
        switch (command) {
            case SUBSCRIBE -> {
                if (isStatsDestination(accessor.getDestination())) {
                    statsSubscriptions.merge(sessionId, 1, Integer::sum);
                }
            }
            case UNSUBSCRIBE -> statsSubscriptions.computeIfPresent(sessionId,
                    (key, count) -> count > 1 ? count - 1 : null);
            case DISCONNECT -> statsSubscriptions.remove(sessionId);
            default -> {
                // CONNECT / SEND / ACK 等帧不改变订阅数
            }
        }
        return message;
    }

    /**
     * 当前是否有会话订阅了统计主题。
     *
     * @return true 表示至少有一个大屏在看
     */
    public boolean hasStatsSubscribers() {
        return !statsSubscriptions.isEmpty();
    }

    /** 当前订阅统计主题的会话数，便于排查时打日志。 */
    public int subscriberCount() {
        return statsSubscriptions.size();
    }

    private static boolean isStatsDestination(String destination) {
        return destination != null && destination.startsWith(STATS_TOPIC_PREFIX);
    }
}
