package com.travelagent.travelplanner.stats.infrastructure.mq;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.stats.domain.StatsEventPublisher;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsMqMetrics;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import com.travelagent.travelplanner.stats.infrastructure.stream.KafkaStatsStreamPublisher;
import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 埋点投递实现：优先把事件发到 RabbitMQ，由消费端异步落库。
 *
 * <p>队列关闭、发送失败、broker 未确认、消息路由不到队列、或处于熔断窗口时，一律直接落库：
 * 埋点丢一条，大屏上就少一条数，比慢一点难解释得多。</p>
 *
 * <p>熔断是为了不让 MQ 故障拖慢接口：投递只要失败一次，接下来 {@code breakerMillis} 毫秒内
 * 不再尝试连接 broker（连不上时每次尝试都要等连接超时），全部直接落库。</p>
 */
@Component
public class RabbitStatsEventPublisher implements StatsEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(RabbitStatsEventPublisher.class);

    /** 等待 broker 确认的消息最多缓存这么多条，超了就不再缓存（只影响 nack 时的兜底，不影响正常投递）。 */
    private static final int PENDING_LIMIT = 500;

    /** 确认等超过这么久还没回来，就当它不会回来了，直接落库。 */
    private static final long PENDING_TIMEOUT_MILLIS = 300_000L;

    private final StatsRepository statsRepository;
    private final KafkaStatsStreamPublisher streamPublisher;
    private final ObjectProvider<RabbitTemplate> rabbitTemplateProvider;
    private final ObjectMapper objectMapper;
    private final boolean mqEnabled;
    private final String exchange;
    private final String routingKey;
    private final long breakerMillis;

    private final AtomicLong published = new AtomicLong();
    private final AtomicLong fallbackToDb = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    /** 已发出、等 broker 确认的事件，确认回来就移除；未确认（nack / 超时）时用它兜底落库。 */
    private final Map<String, PendingEvent> pending = new ConcurrentHashMap<>();

    /** 熔断窗口结束时间戳，0 表示当前不熔断。 */
    private volatile long breakerUntilMillis;

    /**
     * 创建投递器。
     *
     * @param statsRepository 统计仓储
     * @param rabbitTemplateProvider RabbitMQ 模板，未引入依赖或未开启时为空
     * @param streamPublisher Kafka 实时指标支路
     * @param objectMapper JSON 序列化工具
     * @param mqEnabled 是否启用消息队列
     * @param exchange 交换机
     * @param routingKey 路由键
     * @param breakerMillis 投递失败后直接落库的熔断时长
     */
    public RabbitStatsEventPublisher(
            StatsRepository statsRepository,
            ObjectProvider<RabbitTemplate> rabbitTemplateProvider,
            KafkaStatsStreamPublisher streamPublisher,
            ObjectMapper objectMapper,
            @Value("${app.stats.mq.enabled:false}") boolean mqEnabled,
            @Value("${app.stats.mq.exchange:stats.events}") String exchange,
            @Value("${app.stats.mq.routing-key:stats.event}") String routingKey,
            @Value("${app.stats.mq.breaker-millis:5000}") long breakerMillis) {
        this.statsRepository = statsRepository;
        this.rabbitTemplateProvider = rabbitTemplateProvider;
        this.streamPublisher = streamPublisher;
        this.objectMapper = objectMapper;
        this.mqEnabled = mqEnabled;
        this.exchange = exchange;
        this.routingKey = routingKey;
        this.breakerMillis = breakerMillis;
    }

    /**
     * 注册确认与退回回调。
     *
     * <p>只配 publisher-confirm / publisher-returns 而不注册回调，等于配了个寂寞：
     * broker 收了没确认、或者队列被删导致消息被退回，代码这边什么都不知道。</p>
     */
    @PostConstruct
    void registerCallbacks() {
        RabbitTemplate template = rabbitTemplateProvider.getIfAvailable();
        if (template == null) {
            return;
        }
        template.setConfirmCallback((correlation, ack, cause) -> {
            if (correlation == null) {
                return;
            }
            PendingEvent entry = pending.remove(correlation.getId());
            if (!ack) {
                failed.incrementAndGet();
                log.warn("统计事件未被 broker 确认（{}），改为直接落库", cause);
                if (entry != null) {
                    insertLocal(entry.event());
                }
            }
        });
        template.setReturnsCallback(returned -> {
            String body = new String(returned.getMessage().getBody(), StandardCharsets.UTF_8);
            failed.incrementAndGet();
            log.warn("统计事件没有路由到队列（{}），改为直接落库", returned.getReplyText());
            try {
                insertLocal(objectMapper.readValue(body, StatsModels.Event.class));
            } catch (JsonProcessingException exception) {
                log.warn("退回的统计事件无法解析：{}", exception.getMessage());
            }
        });
    }

    @Override
    public void publish(StatsModels.Event event) {
        // Kafka 只负责实时指标支路；即使 RabbitMQ 关闭或熔断，流窗口仍可独立工作。
        streamPublisher.publish(event);
        if (!mqEnabled) {
            insertLocal(event);
            return;
        }
        if (System.currentTimeMillis() < breakerUntilMillis) {
            // 熔断中：broker 刚才连不上，这个窗口内不再尝试，避免每条埋点都卡一次连接超时
            insertLocal(event);
            return;
        }
        RabbitTemplate template = rabbitTemplateProvider.getIfAvailable();
        if (template == null) {
            insertLocal(event);
            return;
        }
        String correlationId = event.eventId() == null ? StatsModels.Event.newEventId() : event.eventId();
        final boolean tracking = pending.size() < PENDING_LIMIT;
        if (tracking) {
            pending.put(correlationId, new PendingEvent(event, System.currentTimeMillis()));
        }
        try {
            template.convertAndSend(exchange, routingKey, objectMapper.writeValueAsString(event),
                    new CorrelationData(correlationId));
            published.incrementAndGet();
        } catch (JsonProcessingException exception) {
            pending.remove(correlationId);
            log.warn("统计事件序列化失败，改为直接落库：{}", exception.getMessage());
            insertLocal(event);
        } catch (RuntimeException exception) {
            pending.remove(correlationId);
            failed.incrementAndGet();
            breakerUntilMillis = System.currentTimeMillis() + breakerMillis;
            log.warn("统计事件投递失败，{} 毫秒内改为直接落库：{}", breakerMillis, exception.getMessage());
            insertLocal(event);
        }
    }

    /**
     * 清理迟迟等不到确认的残留记录：连接抖一下可能把确认丢了，这些事件不能就这么算了。
     */
    @Scheduled(fixedDelayString = "${app.stats.mq.pending-sweep-millis:60000}")
    void sweepPending() {
        if (pending.isEmpty()) {
            return;
        }
        long deadline = System.currentTimeMillis() - PENDING_TIMEOUT_MILLIS;
        List<String> expired = new ArrayList<>();
        pending.forEach((id, entry) -> {
            if (entry.atMillis() < deadline) {
                expired.add(id);
            }
        });
        for (String id : expired) {
            PendingEvent entry = pending.remove(id);
            if (entry != null) {
                failed.incrementAndGet();
                log.warn("统计事件超过 {} 秒未收到确认，改为直接落库：eventId={}",
                        PENDING_TIMEOUT_MILLIS / 1000, id);
                insertLocal(entry.event());
            }
        }
    }

    @Override
    public StatsMqMetrics metrics() {
        return new StatsMqMetrics(mqEnabled, published.get(), fallbackToDb.get(), failed.get(),
                System.currentTimeMillis() < breakerUntilMillis);
    }

    /** 直接落库，并记一次兜底。 */
    private void insertLocal(StatsModels.Event event) {
        statsRepository.insertEvent(event);
        fallbackToDb.incrementAndGet();
    }

    /**
     * 等待确认的事件快照。
     *
     * @param event 埋点事件
     * @param atMillis 发出时间戳
     */
    private record PendingEvent(StatsModels.Event event, long atMillis) {
    }
}
