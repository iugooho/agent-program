package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import java.time.LocalDateTime;

/**
 * 规划任务行。
 *
 * @param id 主键
 * @param taskId 任务 UUID
 * @param itineraryId 关联行程
 * @param ownerId 所有者
 * @param taskType 任务类型
 * @param status 状态
 * @param step 当前步骤
 * @param progress 进度百分比
 * @param message 进度说明
 * @param resultItineraryId 结果行程
 * @param failureReason 失败原因
 * @param createTime 创建时间
 * @param updateTime 更新时间
 */
public record PlanningTaskRow(
        long id,
        String taskId,
        Long itineraryId,
        long ownerId,
        String taskType,
        String status,
        String step,
        int progress,
        String message,
        Long resultItineraryId,
        String failureReason,
        LocalDateTime createTime,
        LocalDateTime updateTime) {
}
