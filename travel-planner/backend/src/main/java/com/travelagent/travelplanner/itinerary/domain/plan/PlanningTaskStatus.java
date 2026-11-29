package com.travelagent.travelplanner.itinerary.domain.plan;

/** 规划任务状态。 */
public enum PlanningTaskStatus {
    /** 已创建，等待执行。 */
    PENDING,
    /** 执行中。 */
    RUNNING,
    /** 执行成功。 */
    SUCCEEDED,
    /** 执行失败。 */
    FAILED
}
