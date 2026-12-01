package com.travelagent.travelplanner.profile.infrastructure.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 画像相关表 Mapper：事件流水、实时特征与画像快照。 */
@Mapper
public interface ProfileMapper {

    /**
     * 插入一条行为事件。
     *
     * @param params 插入参数，插入后回填 id
     * @return 插入行数
     */
    @Insert("""
            INSERT INTO user_events
                (user_id, event_type, target_type, target_id, target_name, dwell_ms, client_time)
            VALUES
                (#{userId}, #{eventType}, #{targetType}, #{targetId}, #{targetName},
                 #{dwellMs}, #{clientTime})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertEvent(Map<String, Object> params);

    /**
     * 查询最近事件。
     *
     * @param userId 用户主键
     * @param limit 条数
     * @return 事件行
     */
    @Select("""
            SELECT id, user_id AS userId, event_type AS eventType, target_type AS targetType,
                   target_id AS targetId, target_name AS targetName, dwell_ms AS dwellMs,
                   client_time AS clientTime, create_time AS createTime
            FROM user_events
            WHERE user_id = #{userId}
            ORDER BY id DESC
            LIMIT #{limit}
            """)
    List<UserEventRow> findRecentEvents(
            @Param("userId") long userId,
            @Param("limit") int limit);

    /**
     * 统计累计事件数。
     *
     * @param userId 用户主键
     * @return 事件数
     */
    @Select("SELECT COUNT(*) FROM user_events WHERE user_id = #{userId}")
    int countEvents(@Param("userId") long userId);

    /**
     * 统计某时间之后的事件数。
     *
     * @param userId 用户主键
     * @param since 起始时间
     * @return 事件数
     */
    @Select("""
            SELECT COUNT(*)
            FROM user_events
            WHERE user_id = #{userId}
              AND create_time >= #{since}
            """)
    int countEventsSince(
            @Param("userId") long userId,
            @Param("since") LocalDateTime since);

    /**
     * 按行为类型统计次数。
     *
     * @param userId 用户主键
     * @return 计数行
     */
    @Select("""
            SELECT event_type AS eventType, COUNT(*) AS total
            FROM user_events
            WHERE user_id = #{userId}
            GROUP BY event_type
            """)
    List<BehaviorCountRow> countByType(@Param("userId") long userId);

    /**
     * 最近一次行为时间。
     *
     * @param userId 用户主键
     * @return 时间
     */
    @Select("SELECT MAX(create_time) FROM user_events WHERE user_id = #{userId}")
    LocalDateTime lastEventAt(@Param("userId") long userId);

    /**
     * 累加实时特征。
     *
     * @param userId 用户主键
     * @param targetType 对象类型
     * @param targetId 对象标识
     * @param targetName 对象名称
     * @param clickDelta 点击增量
     * @param likeDelta 点赞增量
     * @param favoriteDelta 收藏增量
     * @param shareDelta 分享增量
     * @param dwellDelta 停留增量
     * @param scoreDelta 得分增量
     * @param at 行为时间
     * @return 更新行数
     */
    @Update("""
            UPDATE user_interest_features
            SET click_count = click_count + #{clickDelta},
                like_count = like_count + #{likeDelta},
                favorite_count = favorite_count + #{favoriteDelta},
                share_count = share_count + #{shareDelta},
                dwell_ms = dwell_ms + #{dwellDelta},
                score = score + #{scoreDelta},
                target_name = COALESCE(#{targetName}, target_name),
                last_event_at = #{at},
                update_time = CURRENT_TIMESTAMP(6)
            WHERE user_id = #{userId}
              AND target_type = #{targetType}
              AND target_id = #{targetId}
            """)
    int incrementFeature(
            @Param("userId") long userId,
            @Param("targetType") String targetType,
            @Param("targetId") String targetId,
            @Param("targetName") String targetName,
            @Param("clickDelta") int clickDelta,
            @Param("likeDelta") int likeDelta,
            @Param("favoriteDelta") int favoriteDelta,
            @Param("shareDelta") int shareDelta,
            @Param("dwellDelta") long dwellDelta,
            @Param("scoreDelta") double scoreDelta,
            @Param("at") LocalDateTime at);

    /**
     * 新建实时特征。
     *
     * @param userId 用户主键
     * @param targetType 对象类型
     * @param targetId 对象标识
     * @param targetName 对象名称
     * @param clickDelta 点击次数
     * @param likeDelta 点赞次数
     * @param favoriteDelta 收藏次数
     * @param shareDelta 分享次数
     * @param dwellDelta 停留毫秒
     * @param scoreDelta 得分
     * @param at 行为时间
     * @return 插入行数
     */
    @Insert("""
            INSERT INTO user_interest_features
                (user_id, target_type, target_id, target_name, click_count, like_count,
                 favorite_count, share_count, dwell_ms, score, last_event_at)
            VALUES
                (#{userId}, #{targetType}, #{targetId}, #{targetName}, #{clickDelta},
                 #{likeDelta}, #{favoriteDelta}, #{shareDelta}, #{dwellDelta},
                 #{scoreDelta}, #{at})
            """)
    int insertFeature(
            @Param("userId") long userId,
            @Param("targetType") String targetType,
            @Param("targetId") String targetId,
            @Param("targetName") String targetName,
            @Param("clickDelta") int clickDelta,
            @Param("likeDelta") int likeDelta,
            @Param("favoriteDelta") int favoriteDelta,
            @Param("shareDelta") int shareDelta,
            @Param("dwellDelta") long dwellDelta,
            @Param("scoreDelta") double scoreDelta,
            @Param("at") LocalDateTime at);

    /**
     * 查询实时特征，按得分倒序。
     *
     * @param userId 用户主键
     * @param limit 条数
     * @return 特征行
     */
    @Select("""
            SELECT user_id AS userId, target_type AS targetType, target_id AS targetId,
                   target_name AS targetName, click_count AS clickCount, like_count AS likeCount,
                   favorite_count AS favoriteCount, share_count AS shareCount,
                   dwell_ms AS dwellMs, score, last_event_at AS lastEventAt
            FROM user_interest_features
            WHERE user_id = #{userId}
            ORDER BY score DESC, last_event_at DESC
            LIMIT #{limit}
            """)
    List<InterestFeatureRow> findFeatures(
            @Param("userId") long userId,
            @Param("limit") int limit);

    /**
     * 更新画像快照。
     *
     * @param userId 用户主键
     * @param totalEvents 总事件数
     * @param lastEventAt 最近行为时间
     * @return 更新行数
     */
    @Update("""
            UPDATE user_profiles
            SET total_events = #{totalEvents},
                last_event_at = #{lastEventAt},
                update_time = CURRENT_TIMESTAMP(6)
            WHERE user_id = #{userId}
            """)
    int updateSnapshot(
            @Param("userId") long userId,
            @Param("totalEvents") int totalEvents,
            @Param("lastEventAt") LocalDateTime lastEventAt);

    /**
     * 新建画像快照。
     *
     * @param userId 用户主键
     * @param totalEvents 总事件数
     * @param lastEventAt 最近行为时间
     * @return 插入行数
     */
    @Insert("""
            INSERT INTO user_profiles (user_id, total_events, last_event_at)
            VALUES (#{userId}, #{totalEvents}, #{lastEventAt})
            """)
    int insertSnapshot(
            @Param("userId") long userId,
            @Param("totalEvents") int totalEvents,
            @Param("lastEventAt") LocalDateTime lastEventAt);

    /**
     * 读取画像快照里的累计事件数。
     *
     * @param userId 用户主键
     * @return 事件数，无快照时为空
     */
    @Select("SELECT total_events FROM user_profiles WHERE user_id = #{userId}")
    Integer findSnapshotTotal(@Param("userId") long userId);
}
