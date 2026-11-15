package com.travelagent.travelplanner.stats.infrastructure.mq;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 统计事件的 RabbitMQ 拓扑。
 *
 * <p>只有 app.stats.mq.enabled=true 时才声明交换机与队列，本地没起 RabbitMQ 也不会启动失败；
 * 关闭时埋点走直连落库，功能不受影响。</p>
 */
@Configuration
@ConditionalOnProperty(name = "app.stats.mq.enabled", havingValue = "true")
public class StatsMessagingConfig {

    /**
     * 统计事件交换机。
     *
     * @param exchange 交换机名
     * @return 主题交换机
     */
    @Bean
    public TopicExchange statsExchange(@Value("${app.stats.mq.exchange:stats.events}") String exchange) {
        return new TopicExchange(exchange, true, false);
    }

    /**
     * 统计事件队列。
     *
     * @param queue 队列名
     * @return 持久化队列
     */
    @Bean
    public Queue statsQueue(@Value("${app.stats.mq.queue:stats.events.queue}") String queue) {
        return QueueBuilder.durable(queue).build();
    }

    /**
     * 交换机与队列绑定。
     *
     * @param statsQueue 统计队列
     * @param statsExchange 统计交换机
     * @param routingKey 路由键
     * @return 绑定关系
     */
    @Bean
    public Binding statsBinding(
            Queue statsQueue,
            TopicExchange statsExchange,
            @Value("${app.stats.mq.routing-key:stats.event}") String routingKey) {
        return BindingBuilder.bind(statsQueue).to(statsExchange).with(routingKey);
    }
}
