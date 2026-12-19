package com.travelagent.travelplanner.agent.infrastructure;

import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 成稿落库用的线程池。
 *
 * <p>为什么不用 {@code @Async}：项目没有开 {@code @EnableAsync}，靠注解引入另一套代理机制
 * 反而多一层隐式行为。落库是"SSE 收尾之后还要干一会"的活，用显式线程池更好排查。</p>
 *
 * <p>拒绝策略选 {@code CallerRuns}：行程落库不能静默丢，宁可让收尾线程自己跑慢一点。</p>
 */
@Configuration
public class AgentPersistenceConfiguration {

    /** 线程数：落库是低频 IO 活，不需要多。 */
    private static final int CORE_POOL_SIZE = 2;

    /** 峰值线程数。 */
    private static final int MAX_POOL_SIZE = 4;

    /** 排队上限，超出后由调用线程兜底执行。 */
    private static final int QUEUE_CAPACITY = 128;

    /** 关闭时等待在途落库完成的时间。 */
    private static final int AWAIT_TERMINATION_SECONDS = 20;

    /**
     * 成稿落库线程池。
     *
     * @return 线程池
     */
    @Bean("itineraryPersistTaskExecutor")
    public ThreadPoolTaskExecutor itineraryPersistTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(CORE_POOL_SIZE);
        executor.setMaxPoolSize(MAX_POOL_SIZE);
        executor.setQueueCapacity(QUEUE_CAPACITY);
        executor.setThreadNamePrefix("itinerary-persist-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(AWAIT_TERMINATION_SECONDS);
        executor.initialize();
        return executor;
    }
}
