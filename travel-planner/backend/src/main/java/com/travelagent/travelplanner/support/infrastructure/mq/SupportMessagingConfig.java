package com.travelagent.travelplanner.support.infrastructure.mq;

import org.springframework.amqp.core.AnonymousQueue;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 客服事件的 RabbitMQ 拓扑。
 *
 * <p>和统计事件不同，客服事件要的是<b>广播</b>：A 实例上管理员接入了一个会话，
 * 连在 B 实例上的用户也得马上看到"客服已接入"。所以这里不给普通队列——普通队列
 * 在多实例下是竞争消费，一条消息只会被一台机器拿到。用 {@link AnonymousQueue}
 * 让每个实例各自声明一个匿名、独占、连接断开即删的队列，全部绑到同一个交换机上，
 * 就变成了扇出：哪台机器在线，哪台机器就能收到自己那份。</p>
 *
 * <p>只有 {@code app.support.mq.enabled=true} 才声明这些，本地没起 RabbitMQ
 * 也不会启动失败；关闭时事件走进程内直推。</p>
 */
@Configuration
@ConditionalOnProperty(name = "app.support.mq.enabled", havingValue = "true")
public class SupportMessagingConfig {

    /**
     * 客服事件交换机。
     *
     * @param exchange 交换机名
     * @return 持久化主题交换机
     */
    @Bean
    public TopicExchange supportExchange(
            @Value("${app.support.mq.exchange:support.events}") String exchange) {
        return new TopicExchange(exchange, true, false);
    }

    /**
     * 本实例专属的广播队列：匿名、独占、断开即删，重连后自动重建。
     *
     * @return 匿名队列
     */
    @Bean
    public AnonymousQueue supportBroadcastQueue() {
        return new AnonymousQueue();
    }

    /**
     * 广播队列绑定：收 support.message / support.claimed / support.released / support.closed 全部。
     *
     * @param supportBroadcastQueue 本实例队列
     * @param supportExchange 客服交换机
     * @return 绑定关系
     */
    @Bean
    public Binding supportBroadcastBinding(
            AnonymousQueue supportBroadcastQueue,
            TopicExchange supportExchange) {
        return BindingBuilder.bind(supportBroadcastQueue).to(supportExchange).with("support.#");
    }
}
