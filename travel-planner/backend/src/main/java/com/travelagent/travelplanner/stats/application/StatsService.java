package com.travelagent.travelplanner.stats.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import com.travelagent.travelplanner.stats.infrastructure.cache.StatsCache;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 大屏读服务。
 *
 * <p>今天的数字实时算：直接从 stats_event 现统计，配一个两三秒的短缓存挡住并发；
 * 历史日期读 stats_daily 汇总表，保证趋势图一次查询就出，不扫全表。</p>
 */
@Service
public class StatsService {

    private static final Logger log = LoggerFactory.getLogger(StatsService.class);

    private final StatsRepository statsRepository;
    private final StatsAggregator statsAggregator;
    private final StatsCache statsCache;
    private final ObjectMapper objectMapper;
    private final int rankLimit;
    private final Duration realtimeCacheTtl;

    /**
     * 创建读服务。
     *
     * @param statsRepository 统计仓储
     * @param statsAggregator 聚合器
     * @param statsCache 缓存
     * @param objectMapper JSON 工具
     * @param rankLimit 榜单条数上限
     * @param realtimeCacheTtl 当天实时结果的缓存有效期
     */
    public StatsService(StatsRepository statsRepository,
                        StatsAggregator statsAggregator,
                        StatsCache statsCache,
                        ObjectMapper objectMapper,
                        @Value("${app.stats.rank-limit:10}") int rankLimit,
                        @Value("${app.stats.realtime-cache-ttl:2s}") Duration realtimeCacheTtl) {
        this.statsRepository = statsRepository;
        this.statsAggregator = statsAggregator;
        this.statsCache = statsCache;
        this.objectMapper = objectMapper;
        this.rankLimit = rankLimit;
        this.realtimeCacheTtl = realtimeCacheTtl;
    }

    /**
     * 大屏总览。
     *
     * @return 当天汇总与热门目的地
     */
    public StatsOverview overview() {
        LocalDate today = LocalDate.now();
        String cacheKey = "stats:realtime:" + today;
        String cached = statsCache.getRaw(cacheKey);
        if (cached != null) {
            try {
                return objectMapper.readValue(cached, StatsOverview.class);
            } catch (JsonProcessingException exception) {
                log.warn("实时统计缓存解析失败，改为现算：{}", exception.getMessage());
            }
        }
        StatsAggregator.Computed computed = statsAggregator.compute(today);
        StatsOverview overview = new StatsOverview(computed.daily(), computed.cities());
        try {
            statsCache.putRaw(cacheKey, objectMapper.writeValueAsString(overview), realtimeCacheTtl);
        } catch (JsonProcessingException exception) {
            log.warn("实时统计结果序列化失败，跳过缓存：{}", exception.getMessage());
        }
        return overview;
    }

    /**
     * 按天趋势，缺失的日期补 0，保证折线不断；最后一天（今天）用实时数字。
     *
     * @param days 天数
     * @return 趋势点
     */
    public List<StatsModels.TrendPoint> trend(int days) {
        int span = Math.max(1, Math.min(days, 90));
        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(span - 1L);
        List<StatsModels.TrendPoint> rows = statsRepository.findTrend(from, to);
        StatsModels.Daily todayDaily = statsAggregator.compute(to).daily();
        List<StatsModels.TrendPoint> filled = new ArrayList<>(span);
        for (int index = 0; index < span; index++) {
            LocalDate date = from.plusDays(index);
            if (date.equals(to)) {
                filled.add(new StatsModels.TrendPoint(to, todayDaily.uv(), todayDaily.conversationCnt(),
                        todayDaily.tripCnt(), todayDaily.exportCnt(), todayDaily.conversionRate()));
                continue;
            }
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
     * 读取榜单，今天的数据实时算。
     *
     * @param dimType 维度类型
     * @param limit 条数上限
     * @return 榜单
     */
    public List<StatsModels.RankItem> rank(String dimType, int limit) {
        int size = limit <= 0 ? rankLimit : Math.min(limit, rankLimit);
        StatsAggregator.Computed computed = statsAggregator.compute(LocalDate.now());
        if (StatsModels.DIM_CITY.equals(dimType)) {
            return trim(computed.cities(), size);
        }
        if (StatsModels.DIM_EXPORT_TYPE.equals(dimType)) {
            return trim(computed.exportForms(), size);
        }
        return List.of();
    }

    /**
     * 读取智能体环节耗时，今天的数据实时算。
     *
     * @param limit 条数上限
     * @return 环节耗时
     */
    public List<StatsModels.StepPerf> stepPerf(int limit) {
        int size = limit <= 0 ? rankLimit : Math.min(limit, rankLimit);
        List<StatsModels.StepPerf> steps = statsAggregator.compute(LocalDate.now()).steps();
        return steps.size() <= size ? steps : steps.subList(0, size);
    }

    /**
     * 实时推送用的一帧数据：总览 + 环节耗时 + 生成时间。
     *
     * <p>字段名和 /overview、/agent-perf 两个接口保持一致，前端同一套解析逻辑能吃两种来源。</p>
     *
     * @return 推送帧
     */
    public RealtimeFrame realtimeFrame() {
        StatsAggregator.Computed computed = statsAggregator.compute(LocalDate.now());
        StatsModels.Daily daily = computed.daily();
        List<FrameRank> cities = computed.cities().stream()
                .map(item -> new FrameRank(item.dimKey(), item.cnt()))
                .toList();
        List<FrameStep> steps = computed.steps().stream()
                .map(item -> new FrameStep(item.stepName(), item.totalCnt(), item.avgMs()))
                .toList();
        FrameOverview overview = new FrameOverview(daily.statDate().toString(), daily.uv(),
                daily.newUserCnt(), daily.conversationCnt(), daily.tripCnt(), daily.exportCnt(),
                daily.conversionRate(), daily.avgGenerateMs(), daily.toolSuccessRate(),
                daily.degradedCnt(), cities);
        return new RealtimeFrame(LocalDateTime.now().toString(), overview, steps);
    }

    private static List<StatsModels.RankItem> trim(List<StatsModels.RankItem> items, int size) {
        if (items == null) {
            return List.of();
        }
        return items.size() <= size ? items : items.subList(0, size);
    }

    /**
     * 大屏总览数据结构。
     *
     * @param daily 当天汇总
     * @param topCities 热门目的地
     */
    public record StatsOverview(StatsModels.Daily daily, List<StatsModels.RankItem> topCities) {
    }

    /**
     * WebSocket 推送帧。
     *
     * @param ts 生成时间
     * @param overview 总览
     * @param steps 环节耗时
     */
    public record RealtimeFrame(String ts, FrameOverview overview, List<FrameStep> steps) {
    }

    /**
     * 推送帧里的总览，字段名对齐 /overview 接口。
     *
     * @param statDate 统计日期
     * @param uv 活跃用户数
     * @param newUserCnt 新增用户数
     * @param conversationCnt 会话数
     * @param tripCnt 行程数
     * @param exportCnt 导出数
     * @param conversionRate 转化率
     * @param avgGenerateMs 规划平均耗时
     * @param toolSuccessRate 工具成功率
     * @param degradedCnt 降级次数
     * @param topCities 热门目的地
     */
    public record FrameOverview(String statDate, int uv, int newUserCnt, int conversationCnt,
                                int tripCnt, int exportCnt, double conversionRate, int avgGenerateMs,
                                double toolSuccessRate, int degradedCnt, List<FrameRank> topCities) {
    }

    /**
     * 推送帧里的榜单项，字段名对齐 /top 接口。
     *
     * @param name 维度取值
     * @param value 计数
     */
    public record FrameRank(String name, int value) {
    }

    /**
     * 推送帧里的环节耗时，字段名对齐 /agent-perf 接口。
     *
     * @param step 环节名称
     * @param count 执行次数
     * @param avgMs 平均耗时
     */
    public record FrameStep(String step, int count, int avgMs) {
    }
}
