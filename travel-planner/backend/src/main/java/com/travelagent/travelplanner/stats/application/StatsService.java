package com.travelagent.travelplanner.stats.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import com.travelagent.travelplanner.stats.infrastructure.cache.StatsCache;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 大屏读服务。
 *
 * <p>读路径固定为「Redis 缓存 → stats_daily 汇总表」，缓存按天失效；当天还没聚合时先算一次，
 * 所以演示时不必等凌晨任务跑完就有数。</p>
 */
@Service
public class StatsService {

    private static final Logger log = LoggerFactory.getLogger(StatsService.class);

    private final StatsRepository statsRepository;
    private final StatsAggregator statsAggregator;
    private final StatsCache statsCache;
    private final ObjectMapper objectMapper;
    private final int rankLimit;

    /**
     * 创建读服务。
     *
     * @param statsRepository 统计仓储
     * @param statsAggregator 聚合器
     * @param statsCache 缓存
     * @param objectMapper JSON 工具
     * @param rankLimit 榜单条数上限
     */
    public StatsService(StatsRepository statsRepository,
                        StatsAggregator statsAggregator,
                        StatsCache statsCache,
                        ObjectMapper objectMapper,
                        @Value("${app.stats.rank-limit:10}") int rankLimit) {
        this.statsRepository = statsRepository;
        this.statsAggregator = statsAggregator;
        this.statsCache = statsCache;
        this.objectMapper = objectMapper;
        this.rankLimit = rankLimit;
    }

    /**
     * 大屏总览。
     *
     * @return 当天汇总与热门目的地
     */
    public StatsOverview overview() {
        LocalDate today = LocalDate.now();
        String cacheKey = "stats:overview:" + today;
        String cached = statsCache.getRaw(cacheKey);
        if (cached != null) {
            try {
                return objectMapper.readValue(cached, StatsOverview.class);
            } catch (JsonProcessingException exception) {
                log.warn("统计缓存解析失败，改为读库：{}", exception.getMessage());
            }
        }
        StatsModels.Daily daily = todayDaily(today);
        List<StatsModels.RankItem> topCities = statsRepository.findRank(today, StatsModels.DIM_CITY, rankLimit);
        StatsOverview overview = new StatsOverview(daily, topCities);
        try {
            statsCache.putRaw(cacheKey, objectMapper.writeValueAsString(overview));
        } catch (JsonProcessingException exception) {
            log.warn("统计结果序列化失败，跳过缓存：{}", exception.getMessage());
        }
        return overview;
    }

    /**
     * 按天趋势，缺失的日期补 0，保证折线不断。
     *
     * @param days 天数
     * @return 趋势点
     */
    public List<StatsModels.TrendPoint> trend(int days) {
        int span = Math.max(1, Math.min(days, 90));
        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(span - 1L);
        List<StatsModels.TrendPoint> rows = statsRepository.findTrend(from, to);
        List<StatsModels.TrendPoint> filled = new ArrayList<>(span);
        for (int index = 0; index < span; index++) {
            LocalDate date = from.plusDays(index);
            StatsModels.TrendPoint matched = null;
            for (StatsModels.TrendPoint row : rows) {
                if (row.statDate().equals(date)) {
                    matched = row;
                    break;
                }
            }
            filled.add(matched != null ? matched
                    : new StatsModels.TrendPoint(date, 0, 0, 0, 0, 0.0));
        }
        return filled;
    }

    /**
     * 读取某天的榜单。
     *
     * @param dimType 维度类型
     * @param limit 条数上限
     * @return 榜单
     */
    public List<StatsModels.RankItem> rank(String dimType, int limit) {
        int size = limit <= 0 ? rankLimit : Math.min(limit, rankLimit);
        LocalDate today = LocalDate.now();
        todayDaily(today);
        return statsRepository.findRank(today, dimType, size);
    }

    /**
     * 读取某天的智能体环节耗时。
     *
     * @param limit 条数上限
     * @return 环节耗时
     */
    public List<StatsModels.StepPerf> stepPerf(int limit) {
        int size = limit <= 0 ? rankLimit : Math.min(limit, rankLimit);
        LocalDate today = LocalDate.now();
        todayDaily(today);
        return statsRepository.findStepPerf(today, size);
    }

    private StatsModels.Daily todayDaily(LocalDate date) {
        StatsModels.Daily daily = statsRepository.findDaily(date);
        if (daily != null) {
            return daily;
        }
        return statsAggregator.aggregate(date);
    }

    /**
     * 大屏总览数据结构。
     *
     * @param daily 当天汇总
     * @param topCities 热门目的地
     */
    public record StatsOverview(StatsModels.Daily daily, List<StatsModels.RankItem> topCities) {
    }
}
