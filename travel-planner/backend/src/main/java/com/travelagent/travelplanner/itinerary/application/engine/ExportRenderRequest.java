package com.travelagent.travelplanner.itinerary.application.engine;

import com.travelagent.travelplanner.itinerary.domain.plan.SavedItinerary;

/**
 * 渲染请求。
 *
 * @param itinerary 行程快照
 * @param fileName 期望文件名，不含扩展名
 */
public record ExportRenderRequest(SavedItinerary itinerary, String fileName) {

    /**
     * 获取行程内容。
     *
     * @return 行程
     */
    public com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary content() {
        return itinerary.itinerary();
    }
}
