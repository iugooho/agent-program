package com.travelagent.travelplanner.support.infrastructure.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.support.application.SupportEvent;
import com.travelagent.travelplanner.support.application.SupportRealtimePublisher;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 客服事件的消费端：收到就转成本机 WebSocket 推送。
 *
 * <p>消费端刻意做得很薄——不查库、不改状态、不写消息，只做转发。
 * 落库已经在生产者的事务里完成了，这里再查一次库只会引入"读到别人还没提交的数据"
 * 或者把重投变成重复写。消息体本身带着完整的消息和会话快照，够用了。</p>
 *
 * <p>队列用 SpEL 引用 {@code supportBroadcastQueue}：每个实例一个匿名队列，
 * 谁也抢不走谁的消息。</p>
 */
@Component
@ConditionalOnProperty(name = "app.support.mq.enabled", havingValue = "true")
public class SupportEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(SupportEventConsumer.class);

    private final SupportRealtimePublisher publisher;

    private final ObjectMapper objectMapper;

    /**
     * 构造消费端。
     *
     * @param publisher 本机推送
     * @param objectMapper JSON 反序列化
     */
    public SupportEventConsumer(SupportRealtimePublisher publisher, ObjectMapper objectMapper) {
        this.publisher = publisher;
        this.objectMapper = objectMapper;
    }

    /**
     * 收一条事件并推给本机连接。
     *
     * @param body 事件 JSON
     */
    @RabbitListener(queues = "#{supportBroadcastQueue.name}")
    public void onEvent(String body) {
        if (body == null || body.isBlank()) {
            return;
        }
        try {
            SupportEvent event = objectMapper.readValue(body, SupportEvent.class);
            publisher.apply(event);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            // 解析不了的直接丢：重投也还是解析不了，留着只会堵住队列
            log.warn("客服事件无法解析，已丢弃: {}", exception.getMessage());
        }
    }
}
