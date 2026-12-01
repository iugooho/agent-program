package com.travelagent.travelplanner.scheduler.api;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.travelagent.travelplanner.scheduler.domain.ScheduledJob;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 定时任务运行状态响应。
 *
 * @param key 任务标识，手动触发时用它
 * @param target 目标方法全名
 * @param trigger 触发规则
 * @param lastStatus 上次执行状态
 * @param lastFireTime 上次执行时间
 * @param lastError 上次失败原因
 * @param nextFireTime 下次执行时间
 */
@Schema(description = "定时任务运行状态")
public record ScheduledJobResponse(
        @Schema(description = "任务标识，形如 StatsRealtimePublisher.push", example = "StatsRealtimePublisher.push")
        String key,
        @Schema(description = "目标方法全名")
        String target,
        @Schema(description = "触发规则，cron 表达式或固定间隔")
        String trigger,
        @Schema(description = "上次执行状态：NONE / STARTED / SUCCESS / ERROR", example = "SUCCESS")
        String lastStatus,
        @Schema(description = "上次执行时间")
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
        LocalDateTime lastFireTime,
        @Schema(description = "上次失败原因，成功时为空")
        String lastError,
        @Schema(description = "下次预计执行时间")
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
        LocalDateTime nextFireTime) {

    /**
     * 由领域对象转换。
     *
     * @param job 任务快照
     * @return 接口响应体
     */
    public static ScheduledJobResponse from(ScheduledJob job) {
        return new ScheduledJobResponse(
                job.key(),
                job.target(),
                job.trigger(),
                job.lastStatus(),
                toLocal(job.lastFireTime()),
                job.lastError(),
                toLocal(job.nextFireTime()));
    }

    private static LocalDateTime toLocal(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
    }
}
