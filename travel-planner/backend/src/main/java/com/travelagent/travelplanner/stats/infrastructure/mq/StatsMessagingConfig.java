package com.travelagent.travelplanner.stats.infrastructure.mq;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.amqp.support.converter.SimpleMessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.amqp.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 统计事件的 RabbitMQ 拓扑。
 *
 * <p>只有 app.stats.mq.enabled=true 时才声明交换机与队列，本地没起 RabbitMQ 也不会启动失败；
 * 关闭时埋点走直连落库，功能不受影响。</p>
 *
 * <p>主队列挂了死信交换机：消费端处理失败（比如数据库瞬间不可用）时消息进死信队列，
 * 不会在队列里无限重投把消费线程堵死，事后还能从死信队列里捞回来重放。</p>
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
     * 统计事件队列，带死信转发。
     *
     * @param queue 队列名
     * @param deadLetterExchange 死信交换机名
     * @param deadLetterKey 死信路由键
     * @return 持久化队列
     */
    @Bean
    public Queue statsQueue(@Value("${app.stats.mq.queue:stats.events.queue}") String queue,
                            @Value("${app.stats.mq.dead-letter-exchange:stats.events.dlx}") String deadLetterExchange,
                            @Value("${app.stats.mq.dead-letter-routing-key:stats.event.dead}") String deadLetterKey) {
        return QueueBuilder.durable(queue)
                .withArgument("x-dead-letter-exchange", deadLetterExchange)
                .withArgument("x-dead-letter-routing-key", deadLetterKey)
                .build();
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

    /**
     * 死信交换机。
     *
     * @param exchange 死信交换机名
     * @return 直接交换机
     */
    @Bean
    public DirectExchange statsDeadLetterExchange(
            @Value("${app.stats.mq.dead-letter-exchange:stats.events.dlx}") String exchange) {
        return new DirectExchange(exchange, true, false);
    }

    /**
     * 死信队列，消费端处理失败的消息落在这里，等人工重放。
     *
     * @param queue 死信队列名
     * @return 持久化队列
     */
    @Bean
    public Queue statsDeadLetterQueue(@Value("${app.stats.mq.dead-letter-queue:stats.events.dlq}") String queue) {
        return QueueBuilder.durable(queue).build();
    }

    /**
     * 死信队列绑定。
     *
     * @param statsDeadLetterQueue 死信队列
     * @param statsDeadLetterExchange 死信交换机
     * @param deadLetterKey 死信路由键
     * @return 绑定关系
     */
    @Bean
    public Binding statsDeadLetterBinding(
            Queue statsDeadLetterQueue,
            DirectExchange statsDeadLetterExchange,
            @Value("${app.stats.mq.dead-letter-routing-key:stats.event.dead}") String deadLetterKey) {
        return BindingBuilder.bind(statsDeadLetterQueue).to(statsDeadLetterExchange).with(deadLetterKey);
    }

    /**
     * 批量监听的容器工厂。
     *
     * <p>先套用 application.yml 里的 listener.simple 配置（prefetch、并发、批量大小），
     * 只额外打开批量监听，这样消费端一次能拿到多条，一次 SQL 写进库。</p>
     *
     * @param configurer Spring Boot 的容器配置器
     * @param connectionFactory 连接工厂
     * @return 支持批量接收的工厂
     */
    @Bean
    public SimpleRabbitListenerContainerFactory statsBatchListenerFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer,
            ConnectionFactory connectionFactory) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, connectionFactory);
        factory.setBatchListener(true);
        // 默认入站转换会把 text/plain 的 body 变成 String；监听器需要原始 AMQP Message 自己读字节。
        SimpleMessageConverter outbound = new SimpleMessageConverter();
        factory.setMessageConverter(new MessageConverter() {
            @Override
            public org.springframework.amqp.core.Message toMessage(
                    Object object, org.springframework.amqp.core.MessageProperties properties) {
                return outbound.toMessage(object, properties);
            }

            @Override
            public Object fromMessage(org.springframework.amqp.core.Message message) {
                return message;
            }
        });
        return factory;
    }
}
