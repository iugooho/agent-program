package com.travelagent.travelplanner.profile.domain;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 画像仓储：原始事件、实时特征与画像快照。 */
public interface ProfileRepository {

    /**
     * 追加一条行为事件。
     *
     * @param draft 事件参数
     * @return 落库后的事件
     */
    UserEvent append(UserEventDraft draft);

    /**
     * 累加一个对象的实时特征；记录不存在时新建。
     *
     * @param userId 用户主键
     * @param draft 事件参数
     * @param scoreDelta 本次得分增量
     * @param now 本次行为时间
     */
    void increaseFeature(long userId, UserEventDraft draft, double scoreDelta, LocalDateTime now);

    /**
     * 查询用户的实时特征，按得分倒序。
     *
     * @param userId 用户主键
     * @param limit 最多返回条数
     * @return 特征列表
     */
    List<InterestFeature> features(long userId, int limit);

    /**
     * 查询最近的事件。
     *
     * @param userId 用户主键
     * @param limit 最多返回条数
     * @return 事件列表，按时间倒序
     */
    List<UserEvent> recentEvents(long userId, int limit);

    /**
     * 统计累计事件数。
     *
     * @param userId 用户主键
     * @return 事件数
     */
    int countEvents(long userId);

    /**
     * 统计某个时间之后的事件数。
     *
     * @param userId 用户主键
     * @param since 起始时间
     * @return 事件数
     */
    int countEventsSince(long userId, LocalDateTime since);

    /**
     * 按行为类型统计次数。
     *
     * @param userId 用户主键
     * @return 类型到次数的映射
     */
    Map<String, Integer> countByType(long userId);

    /**
     * 最近一次行为时间。
     *
     * @param userId 用户主键
     * @return 时间，没有事件时为空
     */
    LocalDateTime lastEventAt(long userId);

    /**
     * 刷新画像快照（总事件数与最近活跃时间）。
     *
     * @param userId 用户主键
     * @param totalEvents 总事件数
     * @param lastEventAt 最近行为时间
     */
    void upsertSnapshot(long userId, int totalEvents, LocalDateTime lastEventAt);
}
