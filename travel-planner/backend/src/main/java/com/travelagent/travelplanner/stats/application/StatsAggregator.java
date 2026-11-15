package com.travelagent.travelplanner.stats.application;

import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 按天聚合：把 stats_event 与用户表算成大屏要用的汇总行，重跑幂等。 */
@Service
public class StatsAggregator {

    private final StatsRepository statsRepository;
    private final int rankLimit;

    /**
     * 创建聚合器。
     *
     * @param statsRepository 统计仓储
     * @param rankLimit 榜单条数上限
     */
    public StatsAggregator(StatsRepository statsRepository,
                           @Value("${app.stats.rank-limit:10}") int rankLimit) {
        this.statsRepository = statsRepository;
        this.rankLimit = rankLimit;
    }

    /**
     * 只计算结果、不写库，供大屏实时读取今天的数字。
     *
     * @param date 统计日期
     * @return 汇总行 + 维度快照
     */
    public Computed compute(LocalDate date) {
        LocalDateTime start = date.atStartOfDay();
        LocalDateTime end = start.plusDays(1);
        int newUsers = statsRepository.countNewUsers(start, end);
        int uv = statsRepository.countActiveUsers(start, end);
        int conversations = statsRepository.countEvents(StatsModels.EVENT_CONVERSATION_CREATED, start, end);
        int trips = statsRepository.countEvents(StatsModels.EVENT_TRIP_GENERATED, start, end);
        int exports = statsRepository.countEvents(StatsModels.EVENT_EXPORT_COMPLETED, start, end);
        int avgGenerateMs = statsRepository.averageDuration(StatsModels.EVENT_TRIP_GENERATED, start, end);
        int toolTotal = statsRepository.countEvents(StatsModels.EVENT_TOOL_CALLED, start, end);
        int toolSuccess = statsRepository.countSuccess(StatsModels.EVENT_TOOL_CALLED, start, end);
        int degraded = statsRepository.countDegraded(StatsModels.EVENT_TOOL_CALLED, start, end);
        double toolSuccessRate = toolTotal == 0 ? 0.0 : round(toolSuccess * 100.0 / toolTotal);
        double conversionRate = conversations == 0 ? 0.0 : round(trips * 100.0 / conversations);
        StatsModels.Daily daily = new StatsModels.Daily(date, uv, newUsers, conversations, trips, exports,
                trips, avgGenerateMs, toolSuccessRate, degraded, conversionRate);
        List<StatsModels.RankItem> cities = statsRepository.rankEvents(
                StatsModels.EVENT_TRIP_GENERATED, start, end, rankLimit);
        List<StatsModels.RankItem> exportForms = statsRepository.rankEvents(
                StatsModels.EVENT_EXPORT_COMPLETED, start, end, rankLimit);
        List<StatsModels.StepPerf> steps = statsRepository.stepPerf(start, end, rankLimit);
        return new Computed(daily, cities, exportForms, steps);
    }

    /**
     * 聚合某一天并覆盖写入汇总与榜单。
     *
     * <p>四张写入放同一个事务里，中途失败整体回滚，不会留下「汇总换了、榜单还是旧的」的半截数据。</p>
     *
     * @param date 统计日期
     * @return 聚合结果
     */
    @Transactional(rollbackFor = Exception.class)
    public StatsModels.Daily aggregate(LocalDate date) {
        Computed computed = compute(date);
        statsRepository.replaceDaily(computed.daily());
        statsRepository.replaceRank(date, StatsModels.DIM_CITY, computed.cities());
        statsRepository.replaceRank(date, StatsModels.DIM_EXPORT_TYPE, computed.exportForms());
        statsRepository.replaceStepPerf(date, computed.steps());
        return computed.daily();
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    /**
     * 计算结果快照。
     *
     * @param daily 当日汇总
     * @param cities 热门目的地
     * @param exportForms 导出格式分布
     * @param steps 环节耗时
     */
    public record Computed(StatsModels.Daily daily,
                           List<StatsModels.RankItem> cities,
                           List<StatsModels.RankItem> exportForms,
                           List<StatsModels.StepPerf> steps) {
    }
}
