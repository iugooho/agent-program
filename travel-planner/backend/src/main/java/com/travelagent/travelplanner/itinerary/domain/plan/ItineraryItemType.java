package com.travelagent.travelplanner.itinerary.domain.plan;

/** 行程明细类型。 */
public enum ItineraryItemType {
    /** 景点游览。 */
    ATTRACTION,
    /** 用餐。 */
    MEAL,
    /** 城际或市内交通。 */
    TRANSPORT,
    /** 住宿入离。 */
    HOTEL,
    /** 休息与自由活动。 */
    REST,
    /** 购物与服务。 */
    SHOPPING,
    /** 其他服务项。 */
    SERVICE
}
