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
 * <p>今天的数字实时算：直接从 stats_event 现统计，结果放进 2 秒短缓存。
 * 总览、榜单、环节耗时和 WebSocket 推送共用同一份快照，所以同一时刻最多只算一次。</p>
 *
 * <p>并发保护用 Redis 锁做 single-flight：缓存失效瞬间涌进来的请求，只有一个去算，
 * 其余等 60 毫秒重读缓存；等不到就自己算，宁可多算一次也不让接口卡住。</p>
 */
@Service
public class StatsService {

    private static final Logger log = LoggerFactory.getLogger(StatsService.class);

    /** 单次快照计算的锁有效期，计算只要几毫秒，10 秒足够，进程挂掉也不会长期占锁。 */
    private static final Duration SNAPSHOT_LOCK_TTL = Duration.ofSeconds(10);

    /** 抢不到计算锁时，最多等 4 次、每次 60 毫秒，共约 240 毫秒。 */
    private static final int SNAPSHOT_WAIT_TIMES = 4;

    private static final long SNAPSHOT_WAIT_MILLIS = 60L;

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
     * @param statsCache 缓存与锁
     * @param objectMapper JSON 工具
     * @param rankLimit 榜单条数上限
     * @param realtimeCacheTtl 当天实时快照的缓存有效期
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
        Snapshot snapshot = snapshot(LocalDate.now());
        return new StatsOverview(snapshot.daily(), snapshot.cities());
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
        StatsModels.Daily todayDaily = snapshot(to).daily();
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
        Snapshot snapshot = snapshot(LocalDate.now());
        if (StatsModels.DIM_CITY.equals(dimType)) {
            return trim(snapshot.cities(), size);
        }
        if (StatsModels.DIM_EXPORT_TYPE.equals(dimType)) {
            return trim(snapshot.exportForms(), size);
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
        List<StatsModels.StepPerf> steps = snapshot(LocalDate.now()).steps();
        return steps.size() <= size ? steps : steps.subList(0, size);
    }

    /**
     * 实时推送用的一帧数据：总览 + 环节耗时 + 生成时间。
     *
     * <p>字段名和 /overview、/agent-perf 两个接口保持一致，前端同一套解析逻辑能吃两种来源，
     * 而且和这两个接口共用同一份快照，不会一次推送多算一遍。</p>
     *
     * @return 推送帧
     */
    public RealtimeFrame realtimeFrame() {
        Snapshot snapshot = snapshot(LocalDate.now());
        StatsModels.Daily daily = snapshot.daily();
        List<FrameRank> cities = snapshot.cities().stream()
                .map(item -> new FrameRank(item.dimKey(), item.cnt()))
                .toList();
        List<FrameStep> steps = snapshot.steps().stream()
                .map(item -> new FrameStep(item.stepName(), item.totalCnt(), item.avgMs()))
                .toList();
        FrameOverview overview = new FrameOverview(daily.statDate().toString(), daily.uv(),
                daily.newUserCnt(), daily.conversationCnt(), daily.tripCnt(), daily.exportCnt(),
                daily.conversionRate(), daily.avgGenerateMs(), daily.toolSuccessRate(),
                daily.degradedCnt(), cities);
        return new RealtimeFrame(LocalDateTime.now().toString(), overview, steps);
    }

    /**
     * 取某天的快照：先读缓存，没有就抢锁算一次，抢不到等别人算完读缓存。
     *
     * @param date 统计日期
     * @return 快照
     */
    private Snapshot snapshot(LocalDate date) {
        String cacheKey = cacheKey(date);
        Snapshot cached = readSnapshot(cacheKey);
        if (cached != null) {
            return cached;
        }
        String lockKey = "stats:lock:snapshot:" + date;
        boolean locked = statsCache.tryLock(lockKey, SNAPSHOT_LOCK_TTL);
        if (!locked) {
            for (int attempt = 0; attempt < SNAPSHOT_WAIT_TIMES; attempt++) {
                if (!sleepBriefly()) {
                    break;
                }
                cached = readSnapshot(cacheKey);
                if (cached != null) {
                    return cached;
                }
            }
            // 等不到说明算的那台机器也慢了，这里自己算一次，宁可多算也不让接口等超时；
            // 算完照样写缓存（后写覆盖同值无害），免得下一批请求又全部重算
            Snapshot fallback = computeSnapshot(date);
            writeSnapshot(cacheKey, fallback);
            return fallback;
        }
        try {
            cached = readSnapshot(cacheKey);
            if (cached != null) {
                return cached;
            }
            Snapshot fresh = computeSnapshot(date);
            writeSnapshot(cacheKey, fresh);
            return fresh;
        } finally {
            statsCache.unlock(lockKey);
        }
    }

    private Snapshot computeSnapshot(LocalDate date) {
        StatsAggregator.Computed computed = statsAggregator.compute(date);
        return new Snapshot(computed.daily(), computed.cities(), computed.exportForms(), computed.steps());
    }

    private Snapshot readSnapshot(String cacheKey) {
        String cached = statsCache.getRaw(cacheKey);
        if (cached == null) {
            return null;
        }
        try {
            return objectMapper.readValue(cached, Snapshot.class);
        } catch (JsonProcessingException exception) {
            log.warn("实时统计缓存解析失败，改为现算：{}", exception.getMessage());
            return null;
        }
    }

    private void writeSnapshot(String cacheKey, Snapshot snapshot) {
        try {
            statsCache.putRaw(cacheKey, objectMapper.writeValueAsString(snapshot), realtimeCacheTtl);
        } catch (JsonProcessingException exception) {
            log.warn("实时统计快照序列化失败，跳过缓存：{}", exception.getMessage());
        }
    }

    private static String cacheKey(LocalDate date) {
        return "stats:snapshot:" + date;
    }

    private static boolean sleepBriefly() {
        try {
            Thread.sleep(SNAPSHOT_WAIT_MILLIS);
            return true;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static List<StatsModels.RankItem> trim(List<StatsModels.RankItem> items, int size) {
        if (items == null) {
            return List.of();
        }
        return items.size() <= size ? items : items.subList(0, size);
    }

    /**
     * 当天快照，四个读入口共用，序列化后进 Redis。
     *
     * @param daily 当日汇总
     * @param cities 热门目的地
     * @param exportForms 导出格式分布
     * @param steps 环节耗时
     */
    record Snapshot(StatsModels.Daily daily,
                    List<StatsModels.RankItem> cities,
                    List<StatsModels.RankItem> exportForms,
                    List<StatsModels.StepPerf> steps) {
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
