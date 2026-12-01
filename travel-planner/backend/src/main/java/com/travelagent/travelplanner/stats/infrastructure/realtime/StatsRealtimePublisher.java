package com.travelagent.travelplanner.stats.infrastructure.realtime;

import com.travelagent.travelplanner.config.StompSubscriptionCounter;
import com.travelagent.travelplanner.stats.application.StatsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 大屏实时推送。
 *
 * <p>按固定间隔把今天的实时快照推到 /topic/stats/realtime，前端订阅后数字自己跳，不用等轮询。</p>
 *
 * <p>推送前先看一眼有没有人订阅：没人看大屏时直接跳过，连快照都不算。
 * 实测空转 60 秒会打 96 条统计 SQL，全部来自这种「没订阅者仍然每 2 秒算一帧」的空推。</p>
 */
@Component
@ConditionalOnProperty(name = "app.stats.realtime.enabled", havingValue = "true", matchIfMissing = true)
public class StatsRealtimePublisher {

    private static final Logger log = LoggerFactory.getLogger(StatsRealtimePublisher.class);

    /** 大屏订阅的主题。 */
    public static final String TOPIC = "/topic/stats/realtime";

    private final StatsService statsService;
    private final SimpMessagingTemplate messagingTemplate;
    private final ObjectProvider<StompSubscriptionCounter> subscriptionCounterProvider;

    /**
     * 创建推送器。
     *
     * @param statsService 统计读服务
     * @param messagingTemplate STOMP 发送模板
     * @param subscriptionCounterProvider 统计主题的订阅计数
     */
    public StatsRealtimePublisher(StatsService statsService,
                                  SimpMessagingTemplate messagingTemplate,
                                  ObjectProvider<StompSubscriptionCounter> subscriptionCounterProvider) {
        this.statsService = statsService;
        this.messagingTemplate = messagingTemplate;
        this.subscriptionCounterProvider = subscriptionCounterProvider;
    }

    /**
     * 定时推送一帧实时快照。没有订阅者时整轮跳过。
     */
    @Scheduled(fixedDelayString = "${app.stats.realtime.interval-ms:2000}")
    public void pushSnapshot() {
        if (!hasSubscribers()) {
            return;
        }
        try {
            messagingTemplate.convertAndSend(TOPIC, statsService.realtimeFrame());
        } catch (RuntimeException exception) {
            log.warn("实时统计推送失败，下一轮重试：{}", exception.getMessage());
        }
    }

    /**
     * 当前是否存在订阅了统计主题的会话。
     *
     * <p>用入站帧计数器而不是 {@code SimpUserRegistry}：握手阶段没有设置 Principal，
     * 注册表里看不到这类会话，用它判断会永远返回 0 而把推送整段跳过。</p>
     *
     * @return true 表示至少有一个大屏在看
     */
    private boolean hasSubscribers() {
        StompSubscriptionCounter counter = subscriptionCounterProvider.getIfAvailable();
        return counter != null && counter.hasStatsSubscribers();
    }
}
