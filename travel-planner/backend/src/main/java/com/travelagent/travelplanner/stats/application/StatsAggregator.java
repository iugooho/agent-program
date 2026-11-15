package com.travelagent.travelplanner.stats.application;

import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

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
     * 聚合某一天并覆盖写入汇总与榜单。
     *
     * @param date 统计日期
     * @return 聚合结果
     */
    public StatsModels.Daily aggregate(LocalDate date) {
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
        statsRepository.replaceDaily(daily);
        List<StatsModels.RankItem> cities = statsRepository.rankEvents(
                StatsModels.EVENT_TRIP_GENERATED, start, end, rankLimit);
        statsRepository.replaceRank(date, StatsModels.DIM_CITY, cities);
        List<StatsModels.RankItem> exportForms = statsRepository.rankEvents(
                StatsModels.EVENT_EXPORT_COMPLETED, start, end, rankLimit);
        statsRepository.replaceRank(date, StatsModels.DIM_EXPORT_TYPE, exportForms);
        statsRepository.replaceStepPerf(date, statsRepository.stepPerf(start, end, rankLimit));
        return daily;
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
