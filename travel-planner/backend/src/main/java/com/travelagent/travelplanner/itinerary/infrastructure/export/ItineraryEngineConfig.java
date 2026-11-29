package com.travelagent.travelplanner.itinerary.infrastructure.export;

import com.travelagent.travelplanner.itinerary.application.engine.BudgetCalculator;
import com.travelagent.travelplanner.itinerary.application.engine.ConflictValidator;
import com.travelagent.travelplanner.itinerary.application.engine.IncrementalRecomputer;
import com.travelagent.travelplanner.itinerary.application.engine.ItineraryEngineSettings;
import com.travelagent.travelplanner.itinerary.application.engine.ItineraryScheduler;
import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 行程引擎装配：算法组件与导出线程池。
 *
 * <p>全部参数取默认值即可运行，不新增外部依赖；如需外部配置，后续可把
 * {@link ItineraryEngineSettings} 改为绑定 {@code app.export.*} 前缀。</p>
 */
@Configuration
public class ItineraryEngineConfig {

    /**
     * 提供引擎默认配置。
     *
     * @return 引擎配置
     */
    @Bean
    public ItineraryEngineSettings itineraryEngineSettings() {
        return ItineraryEngineSettings.defaults();
    }

    /**
     * 提供排期引擎。
     *
     * @param settings 引擎配置
     * @return 排期引擎
     */
    @Bean
    public ItineraryScheduler itineraryScheduler(ItineraryEngineSettings settings) {
        return new ItineraryScheduler(settings);
    }

    /**
     * 提供预算计算器。
     *
     * @param settings 引擎配置
     * @return 预算计算器
     */
    @Bean
    public BudgetCalculator budgetCalculator(ItineraryEngineSettings settings) {
        return new BudgetCalculator(settings);
    }

    /**
     * 提供冲突校验器。
     *
     * @param settings 引擎配置
     * @return 冲突校验器
     */
    @Bean
    public ConflictValidator conflictValidator(ItineraryEngineSettings settings) {
        return new ConflictValidator(settings);
    }

    /**
     * 提供增量重算器。
     *
     * @param scheduler 排期引擎
     * @param budgetCalculator 预算计算器
     * @return 增量重算器
     */
    @Bean
    public IncrementalRecomputer incrementalRecomputer(
            ItineraryScheduler scheduler,
            BudgetCalculator budgetCalculator) {
        return new IncrementalRecomputer(scheduler, budgetCalculator);
    }

    /**
     * 导出任务专用线程池。
     *
     * @return 线程池执行器
     */
    @Bean(name = "exportTaskThreadPool")
    public TaskExecutor exportTaskThreadPool() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(64);
        executor.setThreadNamePrefix("export-task-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }
}
