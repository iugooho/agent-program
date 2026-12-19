package com.travelagent.travelplanner.stats.infrastructure.mq;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 统计事件消费端：把队列里的埋点攒批落到 stats_event，聚合任务只读这张表。
 *
 * <p>一条行程会产 8 条埋点，逐条消费就是 8 次提交；批量接收后一次 INSERT 写多条，
 * 队列积压时吞吐差别很明显。坏消息单独挑出来丢弃，不影响同批其它消息。</p>
 */
@Component
@ConditionalOnProperty(name = "app.stats.mq.enabled", havingValue = "true")
public class StatsEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(StatsEventConsumer.class);

    private final StatsRepository statsRepository;
    private final ObjectMapper objectMapper;
    private final AtomicLong consumed = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();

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
     * 消费一批统计事件。
     *
     * <p>批量容器可能按 contentType 把每条消息交给监听方法成 String、byte[] 或原始 Message；
     * 方法签名为 {@code List<?>} 并逐项归一，避免把默认转换后的 String 强转成 Message。
     * 自己读字节/文本最稳，缺 contentType 的手工投递也能正常落库。</p>
     *
     * @param messages 消息列表，容器按 batch-size / receive-timeout 攒批
     */
    @RabbitListener(
            queues = "${app.stats.mq.queue:stats.events.queue}",
            containerFactory = "statsBatchListenerFactory")
    public void onEvents(List<?> messages) {
        if (messages == null || messages.isEmpty()) {
            return;
        }
        List<StatsModels.Event> events = new ArrayList<>(messages.size());
        for (Object item : messages) {
            String payload = payloadOf(item);
            if (payload == null) {
                dropped.incrementAndGet();
                log.warn("统计事件消息类型不支持，已丢弃：{}", item == null ? "null" : item.getClass().getName());
                continue;
            }
            try {
                events.add(objectMapper.readValue(payload, StatsModels.Event.class));
            } catch (JsonProcessingException exception) {
                // 坏的 payload 重投多少次都还是坏的，丢掉比堵住消费线程好
                dropped.incrementAndGet();
                log.warn("统计事件解析失败，已丢弃：{}，原因={}", payload, exception.getMessage());
            }
        }
        if (events.isEmpty()) {
            return;
        }
        statsRepository.insertEvents(events);
        consumed.addAndGet(events.size());
    }

    private static String payloadOf(Object item) {
        if (item instanceof Message message) {
            return new String(message.getBody(), StandardCharsets.UTF_8);
        }
        if (item instanceof String text) {
            return text;
        }
        if (item instanceof byte[] bytes) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        return null;
    }

    /**
     * 已落库的事件数。
     *
     * @return 本次启动后的累计条数
     */
    public long consumedCount() {
        return consumed.get();
    }

    /**
     * 解析失败被丢弃的条数。
     *
     * @return 本次启动后的累计条数
     */
    public long droppedCount() {
        return dropped.get();
    }
}
