package com.travelagent.travelplanner.itinerary.application.engine;

import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTask;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTaskStatus;
import java.util.Optional;

/** 规划任务持久化端口。 */
public interface PlanningTaskRepository {

    /**
     * 插入任务。
     *
     * @param task 任务
     * @return 带主键的任务
     */
    PlanningTask insert(PlanningTask task);

    /**
     * 按对外任务标识查询。
     *
     * @param taskId 任务标识
     * @return 任务
     */
    Optional<PlanningTask> findByTaskId(String taskId);

    /**
     * 更新任务进度。
     *
     * @param taskId 任务标识
     * @param step 步骤
     * @param progress 进度
     * @param status 状态
     * @param message 说明
     * @param resultItineraryId 产出行程主键
     * @param failureReason 失败原因
     */
    void updateProgress(
            String taskId,
            String step,
            int progress,
            PlanningTaskStatus status,
            String message,
            Long resultItineraryId,
            String failureReason);
}
