package com.travelagent.travelplanner.stats.infrastructure.realtime;

import com.travelagent.travelplanner.stats.application.StatsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 大屏实时推送。
 *
 * <p>按固定间隔把今天的实时快照推到 /topic/stats/realtime，前端订阅后数字自己跳，不用等轮询。
 * 每次推送读的都是 StatsService 的 2 秒短缓存，所以即使没人订阅，开销也只是两秒一次只读查询。</p>
 */
@Component
@ConditionalOnProperty(name = "app.stats.realtime.enabled", havingValue = "true", matchIfMissing = true)
public class StatsRealtimePublisher {

    private static final Logger log = LoggerFactory.getLogger(StatsRealtimePublisher.class);

    /** 大屏订阅的主题。 */
    public static final String TOPIC = "/topic/stats/realtime";

    private final StatsService statsService;
    private final SimpMessagingTemplate messagingTemplate;

    /**
     * 创建推送器。
     *
     * @param statsService 统计读服务
     * @param messagingTemplate STOMP 发送模板
     */
    public StatsRealtimePublisher(StatsService statsService, SimpMessagingTemplate messagingTemplate) {
        this.statsService = statsService;
        this.messagingTemplate = messagingTemplate;
    }

    /**
     * 定时推送一帧实时快照。
     */
    @Scheduled(fixedDelayString = "${app.stats.realtime.interval-ms:2000}")
    public void pushSnapshot() {
        try {
            messagingTemplate.convertAndSend(TOPIC, statsService.realtimeFrame());
        } catch (RuntimeException exception) {
            log.warn("实时统计推送失败，下一轮重试：{}", exception.getMessage());
        }
    }
}
