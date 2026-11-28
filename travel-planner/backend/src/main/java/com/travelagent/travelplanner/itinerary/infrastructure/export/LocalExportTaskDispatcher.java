package com.travelagent.travelplanner.itinerary.infrastructure.export;

import com.travelagent.travelplanner.itinerary.application.engine.ExportTaskDispatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;

/**
 * 本地线程池派发实现：提交到专用线程池后立即返回。
 *
 * <p>方案要求生产环境走 RabbitMQ 异步任务，这里保留同一端口契约：替换本类为消息生产者即可，
 * 执行器逻辑与消费侧完全复用 {@link ExportTaskExecutor}。</p>
 */
@Component
public class LocalExportTaskDispatcher implements ExportTaskDispatcher {

    private static final Logger LOGGER = LoggerFactory.getLogger(LocalExportTaskDispatcher.class);

    private final TaskExecutor taskExecutor;
    private final ExportTaskExecutor executor;

    /**
     * 创建本地派发器。
     *
     * @param taskExecutor 导出专用线程池
     * @param executor 导出执行器
     */
    public LocalExportTaskDispatcher(
            @Qualifier("exportTaskThreadPool") TaskExecutor taskExecutor,
            ExportTaskExecutor executor) {
        this.taskExecutor = taskExecutor;
        this.executor = executor;
    }

    /**
     * 异步派发导出任务。
     *
     * @param taskId 任务标识
     */
    @Override
    public void dispatch(String taskId) {
        try {
            taskExecutor.execute(() -> executor.execute(taskId));
        } catch (TaskRejectedException exception) {
            LOGGER.warn("导出线程池繁忙，任务转为同步执行: {}", taskId);
            executor.execute(taskId);
        }
    }
}
