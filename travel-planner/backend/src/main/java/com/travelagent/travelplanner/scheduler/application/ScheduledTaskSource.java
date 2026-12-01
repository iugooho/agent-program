package com.travelagent.travelplanner.scheduler.application;

import java.util.Set;
import org.springframework.scheduling.config.ScheduledTask;

/**
 * 定时任务快照来源。
 *
 * <p>直接用 Spring 的 {@code ScheduledTaskHolder} 会把应用层绑死在容器上，
 * 也没法在单测里造任务（{@link ScheduledTask} 的构造器是包内可见的）；这里抽一层，
 * 生产实现读容器，单测给假任务。</p>
 */
public interface ScheduledTaskSource {

    /**
     * 当前容器里所有已注册的定时任务。
     *
     * @return 任务快照，可能为空
     */
    Set<ScheduledTask> snapshot();
}
