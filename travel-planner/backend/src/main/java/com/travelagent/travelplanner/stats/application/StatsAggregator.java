package com.travelagent.travelplanner.stats.application;

import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 按天聚合：把 stats_event 与用户表算成大屏要用的汇总行，重跑幂等。 */
@Service
public class StatsAggregator {

    private static final Logger LOG = LoggerFactory.getLogger(StatsAggregator.class);

    /** 当天没有某类事件时的占位汇总，字段全 0。 */
    private static final StatsModels.EventSummary EMPTY_SUMMARY =
            new StatsModels.EventSummary("", 0, 0, 0, null);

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
     * <p>用户汇总和事件汇总各用一条分组 SQL 拿到，整份快照只有 5 次数据库往返，
     * 2 秒一次的推送才不会把数据库打满。</p>
     *
     * @param date 统计日期
     * @return 汇总行 + 维度快照
     */
    public Computed compute(LocalDate date) {
        LocalDateTime start = date.atStartOfDay();
        LocalDateTime end = start.plusDays(1);
        StatsModels.UserSummary users = statsRepository.summarizeUsers(start, end);
        Map<String, StatsModels.EventSummary> events = statsRepository.summarizeEvents(start, end).stream()
                .collect(Collectors.toMap(StatsModels.EventSummary::eventType, Function.identity()));
        StatsModels.EventSummary conversations = summaryOf(events, StatsModels.EVENT_CONVERSATION_CREATED);
        StatsModels.EventSummary trips = summaryOf(events, StatsModels.EVENT_TRIP_GENERATED);
        StatsModels.EventSummary exports = summaryOf(events, StatsModels.EVENT_EXPORT_COMPLETED);
        StatsModels.EventSummary tools = summaryOf(events, StatsModels.EVENT_TOOL_CALLED);
        StatsModels.EventSummary degraded = summaryOf(events, StatsModels.EVENT_DEGRADED);
        int avgGenerateMs = trips.avgMs() == null ? 0 : trips.avgMs();
        double toolSuccessRate = tools.totalCnt() == 0 ? 0.0 : round(tools.successCnt() * 100.0 / tools.totalCnt());
        int degradedCnt = tools.degradedCnt() + degraded.totalCnt();
        double conversionRate = conversations.totalCnt() == 0
                ? 0.0 : round(trips.totalCnt() * 100.0 / conversations.totalCnt());
        StatsModels.Daily daily = new StatsModels.Daily(date, users.activeUserCnt(), users.newUserCnt(),
                conversations.totalCnt(), trips.totalCnt(), exports.totalCnt(), trips.totalCnt(),
                avgGenerateMs, toolSuccessRate, degradedCnt, conversionRate);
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
        if (statsRepository.isDemo(date)) {
            LOG.info("{} 是演示（demo）汇总行，跳过真实聚合，避免把演示数字冲成真实值", date);
            return statsRepository.findDaily(date);
        }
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

    /** 取某一类事件的汇总，当天没有这类事件时用全 0 占位，避免到处判空。 */
    private static StatsModels.EventSummary summaryOf(Map<String, StatsModels.EventSummary> events, String eventType) {
        return events.getOrDefault(eventType, EMPTY_SUMMARY);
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
