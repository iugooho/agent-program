package com.travelagent.travelplanner.itinerary.domain.plan;

/** 规划任务类型。 */
public enum PlanningTaskType {
    /** 首次规划。 */
    PLAN,
    /** 增量重算。 */
    OPTIMIZE,
    /** 四类导出渲染。 */
    EXPORT
}
