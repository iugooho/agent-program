package com.travelagent.travelplanner.stats.infrastructure.schedule;

import com.travelagent.travelplanner.stats.application.StatsAggregator;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.infrastructure.cache.StatsCache;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 统计聚合定时任务。
 *
 * <p>每 5 分钟补算一次「昨天 + 今天」：昨天因为跨零点收尾，今天因为答辩现场需要当天就有数。
 * 用 Redis 锁保证多实例只有一个节点算，用先删后插保证重复执行不会把数字翻倍。</p>
 */
@Component
public class StatsAggregationScheduler {

    private static final Logger log = LoggerFactory.getLogger(StatsAggregationScheduler.class);

    private final StatsAggregator statsAggregator;
    private final StatsCache statsCache;

    /**
     * 创建任务。
     *
     * @param statsAggregator 聚合器
     * @param statsCache 缓存与锁
     */
    public StatsAggregationScheduler(StatsAggregator statsAggregator, StatsCache statsCache) {
        this.statsAggregator = statsAggregator;
        this.statsCache = statsCache;
    }

    /** 定时补算昨天与今天。 */
    @Scheduled(
            initialDelayString = "${app.stats.aggregation-initial-delay:60000}",
            fixedDelayString = "${app.stats.aggregation-interval:300000}")
    public void scheduledAggregate() {
        LocalDate today = LocalDate.now();
        runOnce(today.minusDays(1));
        runOnce(today);
    }

    /**
     * 聚合指定日期，带分布式锁。
     *
     * @param date 统计日期
     * @return 聚合结果，抢不到锁时返回 null
     */
    public StatsModels.Daily runOnce(LocalDate date) {
        String lockKey = "stats:lock:aggregate:" + date;
        if (!statsCache.tryLock(lockKey)) {
            log.info("统计聚合已被其他实例执行，跳过 {}", date);
            return null;
        }
        try {
            StatsModels.Daily daily = statsAggregator.aggregate(date);
            log.info("统计聚合完成 {}", date);
            return daily;
        } catch (RuntimeException exception) {
            log.error("统计聚合失败 {}，原因={}", date, exception.getMessage(), exception);
            return null;
        } finally {
            statsCache.unlock(lockKey);
        }
    }
}
