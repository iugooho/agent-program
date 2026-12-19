package com.travelagent.travelplanner.stats.infrastructure.stream;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 把原始统计埋点异步写入 Kafka，供 Flink 实时消费。
 *
 * <p>RabbitMQ 负责业务埋点异步落库，Kafka 这条支路负责滚动窗口流指标；两条链路职责不同。
 * Kafka 不可用时只计数告警并短暂熔断，主业务埋点仍走 RabbitMQ -> MySQL。
 * 仅在 {@code app.stats.stream.enabled=true} 时创建生产者。</p>
 */
@Component
public class KafkaStatsStreamPublisher {

    private static final Logger log = LoggerFactory.getLogger(KafkaStatsStreamPublisher.class);

    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final String bootstrapServers;
    private final String topic;
    private final String clientId;
    private final long breakerMillis;
    private final AtomicLong published = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong acknowledged = new AtomicLong();
    private volatile KafkaProducer<String, String> producer;
    private volatile long breakerUntilMillis;

    /**
     * 创建统计流发布器。
     *
     * @param objectMapper JSON 工具
     * @param enabled 是否启用
     * @param bootstrapServers Kafka 地址
     * @param topic 事件主题
     * @param clientId 客户端标识
     * @param breakerMillis 失败熔断时长
     */
    public KafkaStatsStreamPublisher(
            ObjectMapper objectMapper,
            @Value("${app.stats.stream.enabled:false}") boolean enabled,
            @Value("${app.stats.stream.bootstrap-servers:127.0.0.1:9092}") String bootstrapServers,
            @Value("${app.stats.stream.topic:travel-stats-events}") String topic,
            @Value("${app.stats.stream.client-id:travel-planner-backend}") String clientId,
            @Value("${app.stats.stream.breaker-millis:5000}") long breakerMillis) {
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.bootstrapServers = bootstrapServers;
        this.topic = topic;
        this.clientId = clientId;
        this.breakerMillis = breakerMillis;
    }

    /**
     * 异步发送一条埋点；统计支路失败不影响主业务链路。
     *
     * @param event 埋点事件
     */
    public void publish(StatsModels.Event event) {
        if (!enabled || event == null || System.currentTimeMillis() < breakerUntilMillis) {
            return;
        }
        try {
            String value = objectMapper.writeValueAsString(event);
            String key = event.eventType() == null ? "UNKNOWN" : event.eventType();
            producer().send(new ProducerRecord<>(topic, key, value), (metadata, error) -> {
                if (error == null) {
                    acknowledged.incrementAndGet();
                } else {
                    failed.incrementAndGet();
                    log.warn("Kafka 统计事件确认失败：{}", error.getMessage());
                }
            });
            published.incrementAndGet();
        } catch (Exception exception) {
            failed.incrementAndGet();
            dropped.incrementAndGet();
            breakerUntilMillis = System.currentTimeMillis() + breakerMillis;
            log.warn("Kafka 统计事件投递失败，{} 毫秒内暂停该支路：{}", breakerMillis, exception.getMessage());
        }
    }

    private KafkaProducer<String, String> producer() {
        KafkaProducer<String, String> current = producer;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (producer == null) {
                Properties properties = new Properties();
                properties.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
                properties.put(ProducerConfig.CLIENT_ID_CONFIG, clientId);
                properties.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
                properties.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
                properties.put(ProducerConfig.ACKS_CONFIG, "1");
                properties.put(ProducerConfig.RETRIES_CONFIG, "2");
                properties.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, "2000");
                properties.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, "3000");
                properties.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, "5000");
                properties.put(ProducerConfig.LINGER_MS_CONFIG, "10");
                producer = new KafkaProducer<>(properties);
            }
            return producer;
        }
    }

    /** 释放 Kafka 生产者。 */
    @PreDestroy
    public void close() {
        KafkaProducer<String, String> current = producer;
        producer = null;
        if (current != null) {
            current.close(Duration.ofSeconds(2));
        }
    }

    /**
     * 供观测使用的计数快照。
     *
     * @return 发送、确认、失败与丢弃计数
     */
    public long[] counters() {
        return new long[] {published.get(), acknowledged.get(), failed.get(), dropped.get()};
    }
}
