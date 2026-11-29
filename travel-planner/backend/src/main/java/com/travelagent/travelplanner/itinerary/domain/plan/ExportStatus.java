package com.travelagent.travelplanner.itinerary.domain.plan;

/** 导出任务状态。 */
public enum ExportStatus {
    /** 已排队。 */
    PENDING,
    /** 渲染中。 */
    RUNNING,
    /** 已完成。 */
    SUCCEEDED,
    /** 渲染失败。 */
    FAILED,
    /** 下载地址已过期。 */
    EXPIRED
}
