package com.travelagent.travelplanner.stats.infrastructure.mq;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.stats.domain.StatsEventPublisher;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 埋点投递实现：优先把事件发到 RabbitMQ，由消费端异步落库。
 *
 * <p>队列关闭或发送失败时直接落库，保证大屏数据不断档——埋点丢数据比慢一点更难解释。</p>
 */
@Component
public class RabbitStatsEventPublisher implements StatsEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(RabbitStatsEventPublisher.class);

    private final StatsRepository statsRepository;
    private final ObjectProvider<RabbitTemplate> rabbitTemplateProvider;
    private final ObjectMapper objectMapper;
    private final boolean mqEnabled;
    private final String exchange;
    private final String routingKey;

    /**
     * 创建投递器。
     *
     * @param statsRepository 统计仓储
     * @param rabbitTemplateProvider RabbitMQ 模板，未引入依赖时为空
     * @param objectMapper JSON 序列化工具
     * @param mqEnabled 是否启用消息队列
     * @param exchange 交换机
     * @param routingKey 路由键
     */
    public RabbitStatsEventPublisher(
            StatsRepository statsRepository,
            ObjectProvider<RabbitTemplate> rabbitTemplateProvider,
            ObjectMapper objectMapper,
            @Value("${app.stats.mq.enabled:false}") boolean mqEnabled,
            @Value("${app.stats.mq.exchange:stats.events}") String exchange,
            @Value("${app.stats.mq.routing-key:stats.event}") String routingKey) {
        this.statsRepository = statsRepository;
        this.rabbitTemplateProvider = rabbitTemplateProvider;
        this.objectMapper = objectMapper;
        this.mqEnabled = mqEnabled;
        this.exchange = exchange;
        this.routingKey = routingKey;
    }

    @Override
    public void publish(StatsModels.Event event) {
        RabbitTemplate template = mqEnabled ? rabbitTemplateProvider.getIfAvailable() : null;
        if (template == null) {
            statsRepository.insertEvent(event);
            return;
        }
        try {
            template.convertAndSend(exchange, routingKey, objectMapper.writeValueAsString(event));
        } catch (JsonProcessingException exception) {
            log.warn("统计事件序列化失败，改为直接落库：{}", exception.getMessage());
            statsRepository.insertEvent(event);
        } catch (RuntimeException exception) {
            log.warn("统计事件投递失败，改为直接落库：{}", exception.getMessage());
            statsRepository.insertEvent(event);
        }
    }
}
