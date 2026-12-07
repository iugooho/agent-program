package com.travelagent.travelplanner.stats.infrastructure.mq;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 统计事件消费端：把队列里的埋点落到 stats_event，聚合任务只读这张表。 */
@Component
@ConditionalOnProperty(name = "app.stats.mq.enabled", havingValue = "true")
public class StatsEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(StatsEventConsumer.class);

    private final StatsRepository statsRepository;
    private final ObjectMapper objectMapper;

    /**
     * 创建消费者。
     *
     * @param statsRepository 统计仓储
     * @param objectMapper JSON 反序列化工具
     */
    public StatsEventConsumer(StatsRepository statsRepository, ObjectMapper objectMapper) {
        this.statsRepository = statsRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * 消费一条统计事件。
     *
     * @param payload JSON 原文
     */
    @RabbitListener(queues = "${app.stats.mq.queue:stats.events.queue}")
    public void onEvent(String payload) {
        try {
            StatsModels.Event event = objectMapper.readValue(payload, StatsModels.Event.class);
            statsRepository.insertEvent(event);
        } catch (JsonProcessingException exception) {
            log.warn("统计事件解析失败，已丢弃：{}，原因={}", payload, exception.getMessage());
        }
    }
}
