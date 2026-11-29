package com.travelagent.travelplanner.itinerary.domain.plan;

/** 行程编辑操作类别，对应六类增量重算。 */
public enum ItineraryPatchOperation {
    /** 新增景点。 */
    ADD_ATTRACTION,
    /** 删除景点。 */
    REMOVE_ATTRACTION,
    /** 替换当晚酒店。 */
    REPLACE_HOTEL,
    /** 调整出行天数。 */
    CHANGE_DAYS,
    /** 调整预算。 */
    CHANGE_BUDGET,
    /** 调整当日顺序。 */
    REORDER_ITEMS
}
