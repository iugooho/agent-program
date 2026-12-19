package com.travelagent.travelplanner.stats.infrastructure.persistence;

import com.travelagent.travelplanner.stats.domain.StatsSegmentModels;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 用户画像分组的读取 Mapper。
 *
 * <p>分组口径放在一条 SQL 里做，是为了让本地与 CI 的 MySQL 走同一套语义：
 * 外层按用户聚合出「最近活跃时间 + 事件数」，内层再按窗口切成四档。
 * 只读 {@code stats_event}，不碰业务表，统计口径与埋点完全一致。</p>
 */
@Mapper
public interface StatsSegmentMapper {

    /**
     * 按活跃度汇总各分组的人数与事件量。
     *
     * @param windowStart 统计窗口起点（更早的事件不参与）
     * @param activeSince 最近活跃阈值
     * @param silentSince 沉默阈值
     * @param heavyThreshold 高频活跃的事件数门槛
     * @return 各分组统计行，没有数据时为空列表
     */
    @Select("""
            SELECT t.segment AS segment,
                   COUNT(*) AS userCount,
                   SUM(t.eventCnt) AS eventCount,
                   CAST(AVG(t.eventCnt) AS DOUBLE) AS avgEventCount
            FROM (
                SELECT user_id,
                       COUNT(*) AS eventCnt,
                       CASE
                           WHEN MAX(create_time) >= #{activeSince} AND COUNT(*) >= #{heavyThreshold}
                               THEN 'HEAVY_ACTIVE'
                           WHEN MAX(create_time) >= #{activeSince} THEN 'ACTIVE'
                           WHEN MAX(create_time) >= #{silentSince} THEN 'SILENT'
                           ELSE 'CHURNED'
                       END AS segment
                FROM stats_event
                WHERE user_id IS NOT NULL
                  AND create_time >= #{windowStart}
                GROUP BY user_id
            ) t
            GROUP BY t.segment
            """)
    List<StatsSegmentModels.SegmentRow> summarize(
            @Param("windowStart") LocalDateTime windowStart,
            @Param("activeSince") LocalDateTime activeSince,
            @Param("silentSince") LocalDateTime silentSince,
            @Param("heavyThreshold") int heavyThreshold);
}
