package com.travelagent.travelplanner.itinerary.domain.plan;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 已持久化的行程版本快照。
 *
 * @param id 主键
 * @param tripRequestId 需求主键
 * @param ownerId 所有者主键
 * @param departmentId 所属部门主键
 * @param version 版本号，从 1 递增
 * @param status 版本状态
 * @param current 是否为当前版本
 * @param totalCost 合计费用
 * @param title 标题
 * @param itinerary 行程内容
 * @param shareToken 分享令牌
 * @param createTime 创建时间
 * @param updateTime 更新时间
 */
public record SavedItinerary(
        long id,
        long tripRequestId,
        long ownerId,
        Long departmentId,
        int version,
        ItineraryStatus status,
        boolean current,
        BigDecimal totalCost,
        String title,
        TripItinerary itinerary,
        String shareToken,
        LocalDateTime createTime,
        LocalDateTime updateTime) {

    /**
     * 返回替换行程内容后的新快照。
     *
     * @param newItinerary 新行程
     * @return 新快照
     */
    public SavedItinerary withItinerary(TripItinerary newItinerary) {
        return new SavedItinerary(id, tripRequestId, ownerId, departmentId, version, status, current,
                newItinerary.budget().total(), newItinerary.title(), newItinerary, shareToken,
                createTime, updateTime);
    }

    /**
     * 返回带版本号的新快照。
     *
     * @param newVersion 新版本号
     * @param newCurrent 是否当前版本
     * @return 新快照
     */
    public SavedItinerary withVersion(int newVersion, boolean newCurrent) {
        return new SavedItinerary(id, tripRequestId, ownerId, departmentId, newVersion, status, newCurrent,
                totalCost, title, itinerary, shareToken, createTime, updateTime);
    }
}
