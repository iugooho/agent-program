package com.travelagent.travelplanner.stats.api;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.stats.domain.StatsEventPublisher;
import com.travelagent.travelplanner.stats.domain.StatsMqMetrics;
import com.travelagent.travelplanner.stats.infrastructure.mq.StatsEventConsumer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 埋点队列的观测接口。
 *
 * <p>队列开没开、积压了多少、消费端还在不在，大屏上都要能一眼看到，
 * 否则「埋点走了消息队列」这件事只能靠嘴说。</p>
 */
@RestController
@RequestMapping("/api/v1/admin/stats")
@Tag(name = "统计大屏", description = "大屏读取与聚合触发")
public class StatsMqController {

    private static final Logger log = LoggerFactory.getLogger(StatsMqController.class);

    private final StatsEventPublisher statsEventPublisher;
    private final ObjectProvider<AmqpAdmin> amqpAdminProvider;
    private final ObjectProvider<RabbitTemplate> rabbitTemplateProvider;
    private final ObjectProvider<StatsEventConsumer> consumerProvider;
    private final String queue;
    private final String deadLetterQueue;
    private final String exchange;
    private final String routingKey;

    /**
     * 创建控制器。
     *
     * @param statsEventPublisher 埋点投递器
     * @param amqpAdminProvider AMQP 管理端，队列关闭时为空
     * @param rabbitTemplateProvider AMQP 模板，队列关闭时为空
     * @param consumerProvider 消费端，队列关闭时为空
     * @param queue 主队列名
     * @param deadLetterQueue 死信队列名
     * @param exchange 主交换机名
     * @param routingKey 主路由键
     */
    public StatsMqController(StatsEventPublisher statsEventPublisher,
                             ObjectProvider<AmqpAdmin> amqpAdminProvider,
                             ObjectProvider<RabbitTemplate> rabbitTemplateProvider,
                             ObjectProvider<StatsEventConsumer> consumerProvider,
                             @Value("${app.stats.mq.queue:stats.events.queue}") String queue,
                             @Value("${app.stats.mq.dead-letter-queue:stats.events.dlq}") String deadLetterQueue,
                             @Value("${app.stats.mq.exchange:stats.events}") String exchange,
                             @Value("${app.stats.mq.routing-key:stats.event}") String routingKey) {
        this.statsEventPublisher = statsEventPublisher;
        this.amqpAdminProvider = amqpAdminProvider;
        this.rabbitTemplateProvider = rabbitTemplateProvider;
        this.consumerProvider = consumerProvider;
        this.queue = queue;
        this.deadLetterQueue = deadLetterQueue;
        this.exchange = exchange;
        this.routingKey = routingKey;
    }

    /**
     * 读取埋点队列状态。
     *
     * @return 队列状态
     */
    @GetMapping("/mq")
    @Operation(summary = "埋点队列状态：积压、消费者数、死信堆积与投递统计")
    @PreAuthorize("hasAuthority('admin.dashboard.access')")
    public ApiResponse<StatsResponses.MqStatus> mq() {
        StatsMqMetrics metrics = statsEventPublisher.metrics();
        long ready = 0;
        long dead = 0;
        int consumers = 0;
        boolean connected = false;
        AmqpAdmin admin = amqpAdminProvider.getIfAvailable();
        if (metrics.enabled() && admin != null) {
            try {
                QueueInformation info = admin.getQueueInfo(queue);
                QueueInformation deadInfo = admin.getQueueInfo(deadLetterQueue);
                ready = info == null ? 0 : info.getMessageCount();
                consumers = info == null ? 0 : info.getConsumerCount();
                dead = deadInfo == null ? 0 : deadInfo.getMessageCount();
                connected = true;
            } catch (RuntimeException exception) {
                // broker 掉了读不到队列信息，接口不能跟着 500，状态里标成未连接就够了
                log.debug("读取队列信息失败：{}", exception.getMessage());
            }
        }
        StatsEventConsumer consumer = consumerProvider.getIfAvailable();
        long consumed = consumer == null ? 0 : consumer.consumedCount();
        long dropped = consumer == null ? 0 : consumer.droppedCount();
        return ApiResponse.ok(new StatsResponses.MqStatus(
                metrics.enabled(), queue, deadLetterQueue, ready, consumers, dead,
                metrics.published(), metrics.fallbackToDb(), metrics.failed(),
                consumed, dropped, metrics.breakerOpen(), connected));
    }

    /**
     * 把死信队列里的消息搬回主队列。
     *
     * <p>消费失败的消息进死信后不会自己回来，得有人手动捞。这个接口就是那只手：
     * 数据库抖动恢复以后，调一次就能把积压的埋点补回正常链路。</p>
     *
     * @param limit 本次最多搬多少条
     * @return 搬运结果
     */
    @PostMapping("/mq/replay")
    @Operation(summary = "死信重放：把死信队列里的消息搬回主队列")
    @PreAuthorize("hasAuthority('admin.dashboard.access')")
    public ApiResponse<StatsResponses.Replay> replay(
            @RequestParam(defaultValue = "100") int limit) {
        RabbitTemplate template = rabbitTemplateProvider.getIfAvailable();
        boolean enabled = statsEventPublisher.metrics().enabled();
        if (!enabled || template == null) {
            return ApiResponse.ok(new StatsResponses.Replay(0, 0, false));
        }
        int max = Math.min(Math.max(limit, 1), 1000);
        int replayed = 0;
        for (int i = 0; i < max; i++) {
            Message message = template.receive(deadLetterQueue);
            if (message == null) {
                break;
            }
            // 死信头留着会让下次死信计数失真，搬回去之前摘掉
            message.getMessageProperties().getHeaders().remove("x-death");
            try {
                template.send(exchange, routingKey, message);
                replayed++;
            } catch (RuntimeException exception) {
                // 主链路还是坏的：这条留在死信队列里等下次，不能在这儿丢了
                log.warn("死信重放失败，剩余消息留在死信队列：{}", exception.getMessage());
                requeueToDeadLetter(template, message);
                break;
            }
        }
        long remaining = deadLetterCount();
        log.info("死信重放完成：搬回 {} 条，死信队列还剩 {} 条", replayed, remaining);
        return ApiResponse.ok(new StatsResponses.Replay(replayed, remaining, true));
    }

    /** 死信队列当前积压条数，读不到返回 0。 */
    private long deadLetterCount() {
        AmqpAdmin admin = amqpAdminProvider.getIfAvailable();
        if (admin == null) {
            return 0;
        }
        try {
            QueueInformation info = admin.getQueueInfo(deadLetterQueue);
            return info == null ? 0 : info.getMessageCount();
        } catch (RuntimeException exception) {
            log.debug("读取死信队列积压失败：{}", exception.getMessage());
            return 0;
        }
    }

    /** 兜底：重放失败时把消息塞回死信队列，尽量不丢。 */
    private void requeueToDeadLetter(RabbitTemplate template, Message message) {
        try {
            template.send(deadLetterQueue, message);
        } catch (RuntimeException exception) {
            log.warn("死信回塞也失败，这条消息只留在日志里：{}", exception.getMessage());
        }
    }
}
