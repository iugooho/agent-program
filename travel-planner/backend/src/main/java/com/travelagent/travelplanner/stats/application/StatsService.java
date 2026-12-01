package com.travelagent.travelplanner.stats.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.common.online.OnlineUserTracker;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import com.travelagent.travelplanner.stats.infrastructure.cache.StatsCache;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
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

    /** 本地快照的可复用时长：Redis 抖动或并发撞车时先用它顶着，不阻塞请求也不打数据库。 */
    private static final long STALE_MAX_AGE_MILLIS = 30_000L;

    /** 本机同一时刻只让一个线程去算快照，其余线程直接读本地快照。 */
    private final AtomicBoolean computing = new AtomicBoolean(false);

    /** 榜单最多累计多少天，防止一次查询跨太长时间。 */
    private static final int MAX_RANK_DAYS = 30;

    /** 最近一次算成功的结果，Redis 不可用时作为兜底。 */
    private volatile Snapshot lastSnapshot;

    private volatile long lastSnapshotAtMillis;

    private final StatsRepository statsRepository;
    private final StatsAggregator statsAggregator;
    private final StatsCache statsCache;
    private final ObjectMapper objectMapper;
    private final int rankLimit;
    private final Duration realtimeCacheTtl;
    private final ObjectProvider<OnlineUserTracker> onlineUserTrackerProvider;

    /**
     * 创建读服务。
     *
     * @param statsRepository 统计仓储
     * @param statsAggregator 聚合器
     * @param statsCache 缓存与锁
     * @param objectMapper JSON 工具
     * @param rankLimit 榜单条数上限
     * @param realtimeCacheTtl 当天实时快照的缓存有效期
     * @param onlineUserTrackerProvider 在线用户登记（Redis 开关不同实现也不同，这里按需取）
     */
    public StatsService(StatsRepository statsRepository,
                        StatsAggregator statsAggregator,
                        StatsCache statsCache,
                        ObjectMapper objectMapper,
                        @Value("${app.stats.rank-limit:10}") int rankLimit,
                        @Value("${app.stats.realtime-cache-ttl:2s}") Duration realtimeCacheTtl,
                        ObjectProvider<OnlineUserTracker> onlineUserTrackerProvider) {
        this.statsRepository = statsRepository;
        this.statsAggregator = statsAggregator;
        this.statsCache = statsCache;
        this.objectMapper = objectMapper;
        this.rankLimit = rankLimit;
        this.realtimeCacheTtl = realtimeCacheTtl;
        this.onlineUserTrackerProvider = onlineUserTrackerProvider;
    }

    /**
     * 大屏总览。
     *
     * @return 当天汇总与热门目的地
     */
    public StatsOverview overview() {
        Snapshot snapshot = snapshot(LocalDate.now());
        return new StatsOverview(snapshot.daily(), snapshot.cities(), onlineUsers());
    }

    /**
     * 当前在线人数。
     *
     * <p>口径是「最近 2 分钟内有带令牌请求的用户」，不是「今天登录过的人」——
     * 后者退出登录也不会减少，和「有几人在用」是两件事。关页面会主动摘掉，所以通常是秒级减少。</p>
     *
     * @return 在线人数，取不到时返回 0
     */
    private int onlineUsers() {
        OnlineUserTracker tracker = onlineUserTrackerProvider.getIfAvailable();
        if (tracker == null) {
            return 0;
        }
        try {
            return tracker.count();
        } catch (RuntimeException exception) {
            log.warn("读取在线人数失败：{}", exception.getMessage());
            return 0;
        }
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
        Map<LocalDate, StatsModels.TrendPoint> byDate = new HashMap<>(span);
        for (StatsModels.TrendPoint row : statsRepository.findTrend(from, to)) {
            byDate.put(row.statDate(), row);
        }
        StatsModels.Daily todayDaily = snapshot(to).daily();
        List<StatsModels.TrendPoint> filled = new ArrayList<>(span);
        for (int index = 0; index < span; index++) {
            LocalDate date = from.plusDays(index);
            if (date.equals(to)) {
                filled.add(new StatsModels.TrendPoint(to, todayDaily.uv(), todayDaily.conversationCnt(),
                        todayDaily.tripCnt(), todayDaily.exportCnt(), todayDaily.conversionRate()));
                continue;
            }
            filled.add(byDate.getOrDefault(date, new StatsModels.TrendPoint(date, 0, 0, 0, 0, 0.0)));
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
        return rank(dimType, limit, 1);
    }

    /**
     * 读取榜单，可按天累计。
     *
     * <p>{@code days=1} 是「今天」，直接实时算；{@code days&gt;1} 是「近 N 天累计」，
     * 历史天数取库里已聚合的汇总，今天这部分仍然实时算，避免今天还没聚合时榜上是空的。</p>
     *
     * @param dimType 维度类型
     * @param limit 条数上限
     * @param days 统计天数，最小 1，最大 30
     * @return 榜单
     */
    public List<StatsModels.RankItem> rank(String dimType, int limit, int days) {
        int size = limit <= 0 ? rankLimit : Math.min(limit, rankLimit);
        if (!StatsModels.DIM_CITY.equals(dimType) && !StatsModels.DIM_EXPORT_TYPE.equals(dimType)) {
            return List.of();
        }
        int span = Math.max(1, Math.min(days, MAX_RANK_DAYS));
        LocalDate today = LocalDate.now();
        List<StatsModels.RankItem> live = todayRank(dimType);
        if (span == 1) {
            return trim(live, size);
        }
        List<StatsModels.RankItem> history = statsRepository.findRankRange(
                today.minusDays(span - 1L), today.minusDays(1L), dimType, rankLimit);
        return mergeAndTrim(history, live, size);
    }

    /** 今天的榜单：直接实时算，不受「今天还没聚合」影响。 */
    private List<StatsModels.RankItem> todayRank(String dimType) {
        Snapshot snapshot = snapshot(LocalDate.now());
        if (StatsModels.DIM_CITY.equals(dimType)) {
            return snapshot.cities();
        }
        return snapshot.exportForms();
    }

    /** 把历史累计和今天实时结果相加，再截断到 size 条。 */
    private List<StatsModels.RankItem> mergeAndTrim(List<StatsModels.RankItem> history,
                                                    List<StatsModels.RankItem> live, int size) {
        Map<String, Integer> merged = new LinkedHashMap<>();
        for (StatsModels.RankItem item : history) {
            merged.merge(item.dimKey(), item.cnt(), Integer::sum);
        }
        for (StatsModels.RankItem item : live) {
            merged.merge(item.dimKey(), item.cnt(), Integer::sum);
        }
        return merged.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry::getKey))
                .limit(size)
                .map(entry -> new StatsModels.RankItem(entry.getKey(), entry.getValue()))
                .toList();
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
                daily.degradedCnt(), cities, onlineUsers());
        return new RealtimeFrame(LocalDateTime.now().toString(), overview, steps);
    }

    /**
     * 取某天的快照：缓存 → 本地兜底 → 本机单飞 + Redis 锁现算。
     *
     * <p>三层兜底的目的，是让「Redis 抖动、并发撞车、计算变慢」都不把读流量推到数据库，
     * 也不让 Tomcat 线程 sleep 着等别人算完：</p>
     * <ol>
     *   <li>缓存命中直接返回；</li>
     *   <li>Redis 熔断中、或本机已有线程在算，直接返回本地快照；</li>
     *   <li>只有真正抢到计算权的那个线程才查库，抢不到 Redis 锁也不影响返回。</li>
     * </ol>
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
        if (!statsCache.isAvailable()) {
            Snapshot stale = staleSnapshot(date);
            if (stale != null) {
                return stale;
            }
        }
        if (!computing.compareAndSet(false, true)) {
            Snapshot stale = staleSnapshot(date);
            if (stale != null) {
                return stale;
            }
            // 本机还没有任何可用旧值（刚启动）：自己算一次，宁可多算一次也不让接口超时
            return computeSnapshot(date);
        }
        try {
            String lockKey = "stats:lock:snapshot:" + date;
            boolean locked = statsCache.tryLock(lockKey, SNAPSHOT_LOCK_TTL);
            try {
                Snapshot refreshed = readSnapshot(cacheKey);
                if (refreshed != null) {
                    return refreshed;
                }
                if (!statsCache.isAvailable()) {
                    Snapshot stale = staleSnapshot(date);
                    if (stale != null) {
                        return stale;
                    }
                }
                Snapshot fresh = computeSnapshot(date);
                writeSnapshot(cacheKey, fresh);
                return fresh;
            } finally {
                if (locked) {
                    statsCache.unlock(lockKey);
                }
            }
        } finally {
            computing.set(false);
        }
    }

    /** 取本地兜底快照，超过 30 秒就认为太旧，返回 null 让调用方重新算。 */
    private Snapshot staleSnapshot(LocalDate date) {
        Snapshot snapshot = lastSnapshot;
        if (snapshot == null || !snapshot.daily().statDate().equals(date)) {
            return null;
        }
        long ageMillis = System.currentTimeMillis() - lastSnapshotAtMillis;
        return ageMillis <= STALE_MAX_AGE_MILLIS ? snapshot : null;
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
        lastSnapshot = snapshot;
        lastSnapshotAtMillis = System.currentTimeMillis();
        try {
            statsCache.putRaw(cacheKey, objectMapper.writeValueAsString(snapshot), realtimeCacheTtl);
        } catch (JsonProcessingException exception) {
            log.warn("实时统计快照序列化失败，跳过缓存：{}", exception.getMessage());
        }
    }

    private static String cacheKey(LocalDate date) {
        return "stats:snapshot:" + date;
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
     * @param onlineUsers 当前在线人数（最近 2 分钟内有带令牌请求的用户）
     */
    public record StatsOverview(StatsModels.Daily daily, List<StatsModels.RankItem> topCities,
                                int onlineUsers) {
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
     * @param onlineUsers 当前在线人数
     */
    public record FrameOverview(String statDate, int uv, int newUserCnt, int conversationCnt,
                                int tripCnt, int exportCnt, double conversionRate, int avgGenerateMs,
                                double toolSuccessRate, int degradedCnt, List<FrameRank> topCities,
                                int onlineUsers) {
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
     * @param avgMs 平均耗时（毫秒，一位小数）
     */
    public record FrameStep(String step, int count, double avgMs) {
    }
}
