package com.travelagent.travelplanner.itinerary.domain.plan;

/** 行程版本状态。 */
public enum ItineraryStatus {
    /** 草稿，可继续编辑。 */
    DRAFT,
    /** 规划中。 */
    PLANNING,
    /** 已就绪，可导出。 */
    READY,
    /** 规划失败。 */
    FAILED,
    /** 已归档的历史版本。 */
    ARCHIVED
}
