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
     * 统计区间内新增用户数。
     *
     * @param start 起始时间（含）
     * @param end 结束时间（不含）
     * @return 用户数
     */
    int countNewUsers(LocalDateTime start, LocalDateTime end);

    /**
     * 统计区间内活跃用户数。
     *
     * @param start 起始时间（含）
     * @param end 结束时间（不含）
     * @return 用户数
     */
    int countActiveUsers(LocalDateTime start, LocalDateTime end);

    /**
     * 统计区间内某类事件数量。
     *
     * @param eventType 事件类型
     * @param start 起始时间（含）
     * @param end 结束时间（不含）
     * @return 事件数
     */
    int countEvents(String eventType, LocalDateTime start, LocalDateTime end);

    /**
     * 统计区间内某类事件的平均耗时。
     *
     * @param eventType 事件类型
     * @param start 起始时间（含）
     * @param end 结束时间（不含）
     * @return 平均耗时毫秒，没有数据时返回 0
     */
    int averageDuration(String eventType, LocalDateTime start, LocalDateTime end);

    /**
     * 统计区间内某类事件成功次数。
     *
     * @param eventType 事件类型
     * @param start 起始时间（含）
     * @param end 结束时间（不含）
     * @return 成功次数
     */
    int countSuccess(String eventType, LocalDateTime start, LocalDateTime end);

    /**
     * 统计区间内某类事件降级次数。
     *
     * @param eventType 事件类型
     * @param start 起始时间（含）
     * @param end 结束时间（不含）
     * @return 降级次数
     */
    int countDegraded(String eventType, LocalDateTime start, LocalDateTime end);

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
