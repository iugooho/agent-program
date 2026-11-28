package com.travelagent.travelplanner.itinerary.domain.plan;

import java.time.LocalDateTime;

/**
 * 规划任务，支撑异步规划、SSE 重连与失败恢复。
 *
 * @param id 主键
 * @param taskId 对外任务标识
 * @param itineraryId 关联行程主键
 * @param ownerId 所有者主键
 * @param type 任务类型
 * @param status 任务状态
 * @param step 当前步骤
 * @param progress 进度百分比
 * @param message 进度说明
 * @param resultItineraryId 产出行程主键
 * @param failureReason 失败原因
 * @param createTime 创建时间
 * @param updateTime 更新时间
 */
public record PlanningTask(
        long id,
        String taskId,
        Long itineraryId,
        long ownerId,
        PlanningTaskType type,
        PlanningTaskStatus status,
        String step,
        int progress,
        String message,
        Long resultItineraryId,
        String failureReason,
        LocalDateTime createTime,
        LocalDateTime updateTime) {

    /**
     * 返回进入下一步骤的新任务快照。
     *
     * @param newStep 新步骤
     * @param newProgress 新进度
     * @param newStatus 新状态
     * @return 新任务快照
     */
    public PlanningTask advance(String newStep, int newProgress, PlanningTaskStatus newStatus) {
        return new PlanningTask(id, taskId, itineraryId, ownerId, type, newStatus, newStep, newProgress,
                message, resultItineraryId, failureReason, createTime, updateTime);
    }

    /**
     * 判断任务是否已结束。
     *
     * @return true 表示成功或失败
     */
    public boolean finished() {
        return status == PlanningTaskStatus.SUCCEEDED || status == PlanningTaskStatus.FAILED;
    }
}
