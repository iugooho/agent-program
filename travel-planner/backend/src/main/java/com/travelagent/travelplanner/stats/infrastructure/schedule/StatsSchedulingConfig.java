package com.travelagent.travelplanner.stats.infrastructure.schedule;

import jakarta.annotation.PreDestroy;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 定时任务配置：给 {@code @Scheduled} 一个独立线程池。
 *
 * <p>之前只配了 {@code spring.task.scheduling.pool.size: 2}，但这个配置根本没生效：
 * {@code @EnableWebSocketMessageBroker} 会注册一个 {@code messageBrokerTaskScheduler} Bean，
 * Spring Boot 的调度自动配置发现已经有 TaskScheduler 就直接退让，于是所有 {@code @Scheduled}
 * 都跑在 WebSocket 那条单线程 {@code MessageBroker-1} 上——5 分钟一次的聚合执行期间，
 * 2 秒一次的推送被整段堵住，大屏会周期性卡顿。</p>
 *
 * <p>这里用 {@link SchedulingConfigurer} 显式给定时任务换一个 3 线程的调度器：不走「注册 Bean」的路子，
 * 避免同时存在两个 TaskScheduler Bean 导致解析歧义；WebSocket 的心跳另有自己的调度器，两边互不影响。</p>
 */
@Configuration
@EnableScheduling
public class StatsSchedulingConfig implements SchedulingConfigurer {

    /** 至少给「聚合」和「推送」各留一条线程，再留一条给将来新增的任务。 */
    private static final int POOL_SIZE = 3;

    private final ThreadPoolTaskScheduler scheduler = createScheduler();

    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        taskRegistrar.setTaskScheduler(scheduler);
    }

    private static ThreadPoolTaskScheduler createScheduler() {
        ThreadPoolTaskScheduler value = new ThreadPoolTaskScheduler();
        value.setPoolSize(POOL_SIZE);
        value.setThreadNamePrefix("stats-sched-");
        value.setWaitForTasksToCompleteOnShutdown(true);
        value.setAwaitTerminationSeconds(10);
        value.initialize();
        return value;
    }

    /** 容器关闭时停掉调度线程，避免重启过程中还残留执行一半的聚合。 */
    @PreDestroy
    public void shutdown() {
        scheduler.shutdown();
    }
}
