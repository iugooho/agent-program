package com.travelagent.travelplanner.support.application;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 客服事件的分发口：开了 MQ 就广播给所有实例，没开就在本进程里直接推。
 *
 * <p>两个必须守住的点：一是<b>事务提交后</b>才投递，否则消费端可能比库里的消息先到，
 * 前端拿到的 id 在数据库里还查不到；二是<b>MQ 出问题不能影响聊天</b>，发送失败就退回
 * 进程内直推，最坏情况是多实例下少推几台机器，而不是用户消息发不出去。</p>
 */
@Component
public class SupportEventDispatcher {

    private static final Logger log = LoggerFactory.getLogger(SupportEventDispatcher.class);

    private final SupportRealtimePublisher publisher;

    private final ObjectProvider<RabbitTemplate> rabbitTemplateProvider;

    private final ObjectMapper objectMapper;

    private final boolean mqEnabled;

    private final String exchange;

    /**
     * 构造分发器。
     *
     * @param publisher 本机 WebSocket 推送
     * @param rabbitTemplateProvider RabbitTemplate，未启用 MQ 时容器里可能没有
     * @param objectMapper JSON 序列化
     * @param mqEnabled 是否启用 MQ 广播
     * @param exchange 交换机名
     */
    public SupportEventDispatcher(
            SupportRealtimePublisher publisher,
            ObjectProvider<RabbitTemplate> rabbitTemplateProvider,
            ObjectMapper objectMapper,
            @Value("${app.support.mq.enabled:false}") boolean mqEnabled,
            @Value("${app.support.mq.exchange:support.events}") String exchange) {
        this.publisher = publisher;
        this.rabbitTemplateProvider = rabbitTemplateProvider;
        this.objectMapper = objectMapper;
        this.mqEnabled = mqEnabled;
        this.exchange = exchange;
    }

    /**
     * 派发一条事件：在事务里就等提交后再发，不在事务里立即发。
     *
     * @param event 客服事件
     */
    public void dispatch(SupportEvent event) {
        if (event == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deliver(event);
                }
            });
            return;
        }
        deliver(event);
    }

    /** 真正投递：MQ 优先，任何一步不成就退回本机直推。 */
    private void deliver(SupportEvent event) {
        if (!mqEnabled) {
            publisher.apply(event);
            return;
        }
        RabbitTemplate template = rabbitTemplateProvider.getIfAvailable();
        if (template == null) {
            publisher.apply(event);
            return;
        }
        try {
            template.convertAndSend(exchange, event.routingKey(), objectMapper.writeValueAsString(event));
        } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException exception) {
            // 多实例下这条消息可能少推给别的机器，但本机连接一定要收到
            log.warn("客服事件投递 MQ 失败，退回本机推送: type={}, conversationId={}, cause={}",
                    event.type(), event.conversationId(), exception.getMessage());
            publisher.apply(event);
        }
    }
}
