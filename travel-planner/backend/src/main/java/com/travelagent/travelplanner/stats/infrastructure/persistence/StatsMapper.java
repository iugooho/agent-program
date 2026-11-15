package com.travelagent.travelplanner.stats.infrastructure.persistence;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 统计汇总表、维度表与埋点事件表的读写 Mapper。 */
@Mapper
public interface StatsMapper {

    /**
     * 查询某天汇总行。
     *
     * @param date 统计日期
     * @return 汇总行
     */
    @Select("""
            SELECT stat_date AS statDate, uv, new_user_cnt AS newUserCnt,
                   conversation_cnt AS conversationCnt, trip_cnt AS tripCnt,
                   export_cnt AS exportCnt, generate_cnt AS generateCnt,
                   avg_generate_ms AS avgGenerateMs, tool_success_rate AS toolSuccessRate,
                   degraded_cnt AS degradedCnt, conversion_rate AS conversionRate
            FROM stats_daily
            WHERE stat_date = #{date}
            """)
    StatsRows.DailyRow findDaily(@Param("date") LocalDate date);

    /**
     * 查询日期区间的趋势。
     *
     * @param from 起始日期
     * @param to 结束日期
     * @return 趋势行
     */
    @Select("""
            SELECT stat_date AS statDate, uv, conversation_cnt AS conversationCnt,
                   trip_cnt AS tripCnt, export_cnt AS exportCnt, conversion_rate AS conversionRate
            FROM stats_daily
            WHERE stat_date >= #{from} AND stat_date <= #{to}
            ORDER BY stat_date
            """)
    List<StatsRows.TrendRow> findTrend(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * 查询某天某个维度的榜单。
     *
     * @param date 统计日期
     * @param dimType 维度类型
     * @param limit 条数上限
     * @return 榜单行
     */
    @Select("""
            SELECT dim_key AS dimKey, cnt
            FROM stats_dim
            WHERE stat_date = #{date} AND dim_type = #{dimType}
            ORDER BY cnt DESC, dim_key
            LIMIT #{limit}
            """)
    List<StatsRows.RankRow> findRank(
            @Param("date") LocalDate date,
            @Param("dimType") String dimType,
            @Param("limit") int limit);

    /**
     * 查询某天某个维度的环节耗时。
     *
     * @param date 统计日期
     * @param dimType 维度类型
     * @param limit 条数上限
     * @return 环节耗时行
     */
    @Select("""
            SELECT dim_key AS dimKey, cnt, avg_ms AS avgMs
            FROM stats_dim
            WHERE stat_date = #{date} AND dim_type = #{dimType}
            ORDER BY cnt DESC, dim_key
            LIMIT #{limit}
            """)
    List<StatsRows.StepRow> findStepPerf(
            @Param("date") LocalDate date,
            @Param("dimType") String dimType,
            @Param("limit") int limit);

    /**
     * 删除某天汇总行。
     *
     * @param date 统计日期
     * @return 删除行数
     */
    @Delete("DELETE FROM stats_daily WHERE stat_date = #{date}")
    int deleteDaily(@Param("date") LocalDate date);

    /**
     * 写入汇总行。
     *
     * @param statDate 统计日期
     * @param uv 活跃用户数
     * @param newUserCnt 新增用户数
     * @param conversationCnt 会话数
     * @param tripCnt 行程数
     * @param exportCnt 导出数
     * @param generateCnt 规划次数
     * @param avgGenerateMs 规划平均耗时
     * @param toolSuccessRate 工具成功率
     * @param degradedCnt 降级次数
     * @param conversionRate 转化率
     * @return 写入行数
     */
    @Insert("""
            INSERT INTO stats_daily (stat_date, uv, new_user_cnt, conversation_cnt, trip_cnt,
                                     export_cnt, generate_cnt, avg_generate_ms, tool_success_rate,
                                     degraded_cnt, conversion_rate)
            VALUES (#{statDate}, #{uv}, #{newUserCnt}, #{conversationCnt}, #{tripCnt},
                    #{exportCnt}, #{generateCnt}, #{avgGenerateMs}, #{toolSuccessRate},
                    #{degradedCnt}, #{conversionRate})
            """)
    int insertDaily(
            @Param("statDate") LocalDate statDate,
            @Param("uv") int uv,
            @Param("newUserCnt") int newUserCnt,
            @Param("conversationCnt") int conversationCnt,
            @Param("tripCnt") int tripCnt,
            @Param("exportCnt") int exportCnt,
            @Param("generateCnt") int generateCnt,
            @Param("avgGenerateMs") int avgGenerateMs,
            @Param("toolSuccessRate") double toolSuccessRate,
            @Param("degradedCnt") int degradedCnt,
            @Param("conversionRate") double conversionRate);

    /**
     * 删除某天某个维度的榜单。
     *
     * @param date 统计日期
     * @param dimType 维度类型
     * @return 删除行数
     */
    @Delete("DELETE FROM stats_dim WHERE stat_date = #{date} AND dim_type = #{dimType}")
    int deleteRank(@Param("date") LocalDate date, @Param("dimType") String dimType);

    /**
     * 写入一行维度数据。
     *
     * @param date 统计日期
     * @param dimType 维度类型
     * @param dimKey 维度取值
     * @param cnt 计数
     * @param avgMs 平均耗时
     * @return 写入行数
     */
    @Insert("""
            INSERT INTO stats_dim (stat_date, dim_type, dim_key, cnt, avg_ms)
            VALUES (#{date}, #{dimType}, #{dimKey}, #{cnt}, #{avgMs})
            """)
    int insertDim(
            @Param("date") LocalDate date,
            @Param("dimType") String dimType,
            @Param("dimKey") String dimKey,
            @Param("cnt") int cnt,
            @Param("avgMs") int avgMs);

    /**
     * 写入一条埋点事件。
     *
     * @param eventType 事件类型
     * @param userId 用户主键
     * @param durationMs 耗时
     * @param success 是否成功
     * @param degraded 是否降级
     * @param dimKey 维度取值
     * @return 写入行数
     */
    @Insert("""
            INSERT INTO stats_event (event_type, user_id, duration_ms, success, degraded, dim_key)
            VALUES (#{eventType}, #{userId}, #{durationMs}, #{success}, #{degraded}, #{dimKey})
            """)
    int insertEvent(
            @Param("eventType") String eventType,
            @Param("userId") Long userId,
            @Param("durationMs") Integer durationMs,
            @Param("success") boolean success,
            @Param("degraded") boolean degraded,
            @Param("dimKey") String dimKey);

    /**
     * 一条分组 SQL 汇总区间内各类事件：次数、成功数、降级数与平均耗时。
     *
     * <p>以前这里是 6 条独立的 count 查询，每次刷新快照要打 12 次数据库；
     * 改成按 event_type 分组后，整份快照只要 5 条 SQL（2 条用户汇总 + 1 条事件汇总 + 2 条榜单）。</p>
     *
     * @param start 起始时间
     * @param end 结束时间
     * @return 按事件类型的汇总行
     */
    @Select("""
            SELECT event_type AS eventType,
                   COUNT(*) AS totalCnt,
                   SUM(CASE WHEN success = TRUE THEN 1 ELSE 0 END) AS successCnt,
                   SUM(CASE WHEN degraded = TRUE THEN 1 ELSE 0 END) AS degradedCnt,
                   AVG(duration_ms) AS avgMs
            FROM stats_event
            WHERE create_time >= #{start} AND create_time < #{end}
            GROUP BY event_type
            """)
    List<StatsRows.EventSummaryRow> summarizeEvents(
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end);

    /**
     * 一条 SQL 同时拿到区间内的新增用户数与活跃用户数。
     *
     * @param start 起始时间
     * @param end 结束时间
     * @return 用户汇总行
     */
    @Select("""
            SELECT COALESCE(SUM(CASE WHEN status <> 'DELETED'
                                     AND create_time >= #{start} AND create_time < #{end}
                                     THEN 1 ELSE 0 END), 0) AS newUserCnt,
                   COALESCE(SUM(CASE WHEN last_login_time IS NOT NULL
                                     AND last_login_time >= #{start} AND last_login_time < #{end}
                                     THEN 1 ELSE 0 END), 0) AS activeUserCnt
            FROM users
            """)
    StatsRows.UserSummaryRow summarizeUsers(
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end);

    /**
     * 按维度分组统计事件。
     *
     * @param eventType 事件类型
     * @param start 起始时间
     * @param end 结束时间
     * @param limit 条数上限
     * @return 榜单行
     */
    @Select("""
            SELECT dim_key AS dimKey, COUNT(*) AS cnt
            FROM stats_event
            WHERE event_type = #{eventType} AND dim_key IS NOT NULL
              AND create_time >= #{start} AND create_time < #{end}
            GROUP BY dim_key
            ORDER BY cnt DESC, dim_key
            LIMIT #{limit}
            """)
    List<StatsRows.RankRow> rankEvents(
            @Param("eventType") String eventType,
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end,
            @Param("limit") int limit);

    /**
     * 按环节分组统计智能体耗时。
     *
     * @param start 起始时间
     * @param end 结束时间
     * @param limit 条数上限
     * @return 环节耗时行
     */
    @Select("""
            SELECT dim_key AS dimKey, COUNT(*) AS cnt, COALESCE(AVG(duration_ms), 0) AS avgMs
            FROM stats_event
            WHERE event_type = 'AGENT_STEP' AND dim_key IS NOT NULL
              AND create_time >= #{start} AND create_time < #{end}
            GROUP BY dim_key
            ORDER BY cnt DESC, dim_key
            LIMIT #{limit}
            """)
    List<StatsRows.StepRow> stepPerf(
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end,
            @Param("limit") int limit);
}
