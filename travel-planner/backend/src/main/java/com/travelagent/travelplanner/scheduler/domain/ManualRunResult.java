package com.travelagent.travelplanner.scheduler.domain;

/**
 * 手动触发一次定时任务的结果。
 *
 * <p>不复用任务快照，是因为手动调用走的是反射，不经过 Spring 的调度包装，
 * 容器里记录的「上次执行结果」不会因此刷新，拿快照回显会误导运维。</p>
 *
 * @param key 任务标识
 * @param success 是否执行成功
 * @param tookMillis 执行耗时（毫秒）
 */
public record ManualRunResult(String key, boolean success, long tookMillis) {
}
