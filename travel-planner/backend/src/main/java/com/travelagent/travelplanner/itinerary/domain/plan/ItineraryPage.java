package com.travelagent.travelplanner.itinerary.domain.plan;

import java.util.List;

/**
 * keyset 分页结果。
 *
 * @param items 当前页数据
 * @param nextCursor 下一页游标，没有更多时为 null
 * @param hasMore 是否还有下一页
 */
public record ItineraryPage(List<ItinerarySummary> items, Long nextCursor, boolean hasMore) {

    /**
     * 紧凑构造，保证集合字段非空。
     */
    public ItineraryPage {
        items = items == null ? List.of() : List.copyOf(items);
    }

    /**
     * 生成空页。
     *
     * @return 空页
     */
    public static ItineraryPage empty() {
        return new ItineraryPage(List.of(), null, false);
    }
}
