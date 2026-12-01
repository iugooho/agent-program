package com.travelagent.travelplanner.scheduler.domain;

import java.time.Instant;

/**
 * 一个已注册定时任务的运行快照。
 *
 * <p>{@code key} 是后台手动触发的入口，用「类简名.方法名」而不是「类#方法」，
 * 因为 {@code #} 在 URL 里是片段分隔符，放进 path 变量会被截断。</p>
 *
 * @param key 任务标识，形如 {@code StatsRealtimePublisher.push}
 * @param target 目标方法全名，便于运维定位代码
 * @param trigger 触发规则的可读描述，cron 表达式或固定间隔
 * @param lastStatus 上次执行状态：NONE / STARTED / SUCCESS / ERROR
 * @param lastFireTime 上次执行时间
 * @param lastError 上次失败原因，成功时为 null
 * @param nextFireTime 下次预计执行时间
 */
public record ScheduledJob(
        String key,
        String target,
        String trigger,
        String lastStatus,
        Instant lastFireTime,
        String lastError,
        Instant nextFireTime) {
}
