package com.travelagent.travelplanner.itinerary.application.engine;

import com.travelagent.travelplanner.itinerary.domain.plan.ItinerarySummary;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryVersionSummary;
import com.travelagent.travelplanner.itinerary.domain.plan.SavedItinerary;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** 行程持久化端口。实现位于 infrastructure 层。 */
public interface ItineraryRepository {

    /**
     * 插入一个新的行程版本。
     *
     * @param itinerary 待插入快照，需自带版本号与当前标记
     * @return 带主键的快照
     */
    SavedItinerary insert(SavedItinerary itinerary);

    /**
     * 使用乐观锁更新当前版本内容。
     *
     * @param itineraryId 行程主键
     * @param expectedVersion 期望的版本号
     * @param newVersion 更新后的版本号
     * @param content 新行程内容
     * @param totalCost 合计费用
     * @return true 表示更新成功，false 表示版本已变化
     */
    boolean updateWithVersion(
            long itineraryId,
            int expectedVersion,
            int newVersion,
            TripItinerary content,
            java.math.BigDecimal totalCost);

    /**
     * 使用乐观锁把当前版本标记为非当前。
     *
     * <p>返回 false 说明版本号已被其他请求改写，调用方应返回 409。</p>
     *
     * @param itineraryId 行程主键
     * @param expectedVersion 期望的版本号
     * @return true 表示关闭成功
     */
    boolean closeCurrent(long itineraryId, int expectedVersion);

    /**
     * 把指定版本标记为当前版本，并把同需求其他版本置为非当前。
     *
     * @param tripRequestId 需求主键
     * @param version 目标版本号
     */
    void switchCurrent(long tripRequestId, int version);

    /**
     * 按主键查询。
     *
     * @param itineraryId 行程主键
     * @return 快照
     */
    Optional<SavedItinerary> findById(long itineraryId);

    /**
     * 按需求查询当前版本。
     *
     * @param tripRequestId 需求主键
     * @return 快照
     */
    Optional<SavedItinerary> findCurrentByRequest(long tripRequestId);

    /**
     * 按分享令牌查询。
     *
     * @param shareToken 分享令牌
     * @return 快照
     */
    Optional<SavedItinerary> findByShareToken(String shareToken);

    /**
     * 查询某行程的全部历史版本。
     *
     * @param itineraryId 行程主键
     * @return 版本摘要，按版本号倒序
     */
    List<ItineraryVersionSummary> findVersions(long itineraryId);

    /**
     * keyset 分页查询可见行程。
     *
     * @param userId 当前用户主键
     * @param allData 是否全部数据
     * @param selfAllowed 是否允许本人数据
     * @param departmentIds 可见部门主键
     * @param keyword 关键词，可为 null
     * @param cursor 游标，可为 null
     * @param limit 页大小
     * @return 行程摘要
     */
    List<ItinerarySummary> search(
            long userId,
            boolean allData,
            boolean selfAllowed,
            Set<Long> departmentIds,
            String keyword,
            Long cursor,
            int limit);

    /**
     * 删除行程及其明细。
     *
     * @param itineraryId 行程主键
     * @return true 表示删除成功
     */
    boolean delete(long itineraryId);

    /**
     * 删除同一需求下的全部版本及其明细，用于列表页整条删除。
     *
     * @param tripRequestId 需求主键
     * @return 被删除的行程行数
     */
    int deleteByRequest(long tripRequestId);

    /**
     * 重建某版本的按天与按项明细行。
     *
     * @param itineraryId 行程主键
     * @param version 版本号
     * @param content 行程内容
     */
    void replaceDetailRows(long itineraryId, int version, TripItinerary content);

    /**
     * 生成或刷新分享令牌。
     *
     * @param itineraryId 行程主键
     * @param shareToken 分享令牌
     */
    void updateShareToken(long itineraryId, String shareToken);
}
