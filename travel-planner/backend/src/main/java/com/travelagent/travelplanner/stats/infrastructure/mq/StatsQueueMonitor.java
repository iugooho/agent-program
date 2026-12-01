package com.travelagent.travelplanner.stats.infrastructure.mq;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 队列积压巡检。
 *
 * <p>大屏上那个"待消费 N"只在有人盯着的时候有用；没人看的时候，积压要靠日志喊一声。
 * 连续两次检查都超阈值才报警，避免一次流量尖峰就刷屏。</p>
 */
@Component
@ConditionalOnProperty(name = "app.stats.mq.enabled", havingValue = "true")
public class StatsQueueMonitor {

    private static final Logger log = LoggerFactory.getLogger(StatsQueueMonitor.class);

    private final ObjectProvider<AmqpAdmin> amqpAdminProvider;
    private final String queue;
    private final long threshold;

    /** 连续超阈值的次数。 */
    private int streak;

    /**
     * 创建巡检器。
     *
     * @param amqpAdminProvider AMQP 管理端
     * @param queue 主队列名
     * @param threshold 积压阈值
     */
    public StatsQueueMonitor(ObjectProvider<AmqpAdmin> amqpAdminProvider,
                             @Value("${app.stats.mq.queue:stats.events.queue}") String queue,
                             @Value("${app.stats.mq.backlog-alert-threshold:500}") long threshold) {
        this.amqpAdminProvider = amqpAdminProvider;
        this.queue = queue;
        this.threshold = threshold;
    }

    /**
     * 定时读一次队列深度，超阈值就报警。
     */
    @Scheduled(fixedDelayString = "${app.stats.mq.backlog-check-millis:60000}")
    public void checkBacklog() {
        AmqpAdmin admin = amqpAdminProvider.getIfAvailable();
        if (admin == null) {
            return;
        }
        long ready;
        try {
            QueueInformation info = admin.getQueueInfo(queue);
            ready = info == null ? 0 : info.getMessageCount();
        } catch (RuntimeException exception) {
            // broker 不通的时候不报积压，投递端那套熔断会自己兜底
            log.debug("积压巡检读不到队列：{}", exception.getMessage());
            return;
        }
        if (ready > threshold) {
            streak++;
            if (streak >= 2) {
                log.warn("埋点队列积压 {} 条（阈值 {}，连续 {} 次超限），检查消费端与数据库状态", ready, threshold, streak);
            }
        } else {
            streak = 0;
        }
    }
}
