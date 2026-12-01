package com.travelagent.travelplanner.stats.domain;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 统计仓储：聚合任务读事件、写汇总，大屏只读汇总。 */
public interface StatsRepository {

    /**
     * 读取某天的汇总行。
     *
     * @param date 统计日期
     * @return 汇总行，没有聚合过时返回 null
     */
    StatsModels.Daily findDaily(LocalDate date);

    /**
     * 判断某天的汇总行是不是演示数据（demo 行不允许被真实聚合覆盖）。
     *
     * @param date 统计日期
     * @return 是演示数据时返回 true
     */
    boolean isDemo(LocalDate date);

    /**
     * 把某天的汇总行标记为演示数据。
     *
     * @param date 统计日期
     */
    void markDemo(LocalDate date);

    /**
     * 读取日期区间内的趋势。
     *
     * @param from 起始日期（含）
     * @param to 结束日期（含）
     * @return 趋势点，按日期升序
     */
    List<StatsModels.TrendPoint> findTrend(LocalDate from, LocalDate to);

    /**
     * 读取某天的榜单。
     *
     * @param date 统计日期
     * @param dimType 维度类型
     * @param limit 条数上限
     * @return 榜单，按计数倒序
     */
    List<StatsModels.RankItem> findRank(LocalDate date, String dimType, int limit);

    /**
     * 读取一段日期的累计榜单（每天计数相加）。
     *
     * @param from 起始日期（含）
     * @param to 结束日期（含）
     * @param dimType 维度类型
     * @param limit 条数上限
     * @return 榜单，按累计计数倒序
     */
    List<StatsModels.RankItem> findRankRange(LocalDate from, LocalDate to, String dimType, int limit);

    /**
     * 读取某天的智能体环节耗时榜。
     *
     * @param date 统计日期
     * @param limit 条数上限
     * @return 环节耗时，按执行次数倒序
     */
    List<StatsModels.StepPerf> findStepPerf(LocalDate date, int limit);

    /**
     * 覆盖写入某天的汇总行（幂等，重跑不会翻倍）。
     *
     * @param daily 汇总行
     */
    void replaceDaily(StatsModels.Daily daily);

    /**
     * 覆盖写入某天某个维度的榜单。
     *
     * @param date 统计日期
     * @param dimType 维度类型
     * @param items 榜单数据
     */
    void replaceRank(LocalDate date, String dimType, List<StatsModels.RankItem> items);

    /**
     * 覆盖写入某天的智能体环节耗时。
     *
     * @param date 统计日期
     * @param items 环节耗时数据
     */
    void replaceStepPerf(LocalDate date, List<StatsModels.StepPerf> items);

    /**
     * 写入一条埋点事件。
     *
     * @param event 事件
     */
    void insertEvent(StatsModels.Event event);

    /**
     * 批量写入埋点事件。
     *
     * <p>一条行程会产 8 条埋点，逐条写就是 8 个事务；攒成一批只提交一次。
     * 默认实现退化成逐条写，具体实现可以覆盖成真正的批量 SQL。</p>
     *
     * @param events 事件列表
     */
    default void insertEvents(List<StatsModels.Event> events) {
        events.forEach(this::insertEvent);
    }

    /**
     * 一条 SQL 汇总区间内各类事件（次数、成功数、降级数、平均耗时）。
     *
     * @param start 起始时间（含）
     * @param end 结束时间（不含）
     * @return 按事件类型的汇总，没有的那类事件不出现
     */
    List<StatsModels.EventSummary> summarizeEvents(LocalDateTime start, LocalDateTime end);

    /**
     * 一条 SQL 汇总区间内的新增用户与活跃用户。
     *
     * @param start 起始时间（含）
     * @param end 结束时间（不含）
     * @return 用户汇总
     */
    StatsModels.UserSummary summarizeUsers(LocalDateTime start, LocalDateTime end);

    /**
     * 按维度分组统计某类事件。
     *
     * @param eventType 事件类型
     * @param start 起始时间（含）
     * @param end 结束时间（不含）
     * @param limit 条数上限
     * @return 榜单，按计数倒序
     */
    List<StatsModels.RankItem> rankEvents(String eventType, LocalDateTime start, LocalDateTime end, int limit);

    /**
     * 按环节分组统计智能体耗时。
     *
     * @param start 起始时间（含）
     * @param end 结束时间（不含）
     * @param limit 条数上限
     * @return 环节耗时，按执行次数倒序
     */
    List<StatsModels.StepPerf> stepPerf(LocalDateTime start, LocalDateTime end, int limit);
}
