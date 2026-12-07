package com.travelagent.travelplanner.scheduler.infrastructure;

import com.travelagent.travelplanner.scheduler.application.ScheduledTaskSource;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.stereotype.Component;

/**
 * 从 Spring 容器读定时任务快照。
 *
 * <p>{@code @EnableScheduling} 会注册 {@code ScheduledAnnotationBeanPostProcessor}，它实现了
 * {@link ScheduledTaskHolder}，这里把容器里所有 holder 的任务汇总起来——应用自己没写过任何
 * 调度注册代码，加不加任务都不用改这里。</p>
 */
@Component
public class SpringScheduledTaskSource implements ScheduledTaskSource {

    private final ObjectProvider<ScheduledTaskHolder> holders;

    /**
     * 创建任务来源。
     *
     * @param holders 容器里的任务持有者，可能一个都没有（例如测试切片）
     */
    public SpringScheduledTaskSource(ObjectProvider<ScheduledTaskHolder> holders) {
        this.holders = holders;
    }

    @Override
    public Set<ScheduledTask> snapshot() {
        Set<ScheduledTask> tasks = new LinkedHashSet<>();
        holders.orderedStream().forEach(holder -> tasks.addAll(holder.getScheduledTasks()));
        return tasks;
    }
}
