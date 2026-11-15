package com.travelagent.travelplanner.stats.application;

import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import com.travelagent.travelplanner.stats.infrastructure.cache.StatsCache;
import java.time.LocalDate;
import org.springframework.stereotype.Service;

/** 手动聚合入口：接口层调它补数，与定时任务共用同一把 Redis 锁。 */
@Service
public class StatsAggregationFacade {

    private final StatsAggregator statsAggregator;
    private final StatsRepository statsRepository;
    private final StatsCache statsCache;

    /**
     * 创建入口。
     *
     * @param statsAggregator 聚合器
     * @param statsRepository 统计仓储
     * @param statsCache 缓存与锁
     */
    public StatsAggregationFacade(StatsAggregator statsAggregator,
                                  StatsRepository statsRepository,
                                  StatsCache statsCache) {
        this.statsAggregator = statsAggregator;
        this.statsRepository = statsRepository;
        this.statsCache = statsCache;
    }

    /**
     * 聚合指定日期。
     *
     * @param date 统计日期
     * @return 聚合结果
     */
    public StatsModels.Daily aggregate(LocalDate date) {
        String lockKey = "stats:lock:aggregate:" + date;
        boolean locked = statsCache.tryLock(lockKey);
        if (!locked) {
            StatsModels.Daily existing = statsRepository.findDaily(date);
            if (existing != null) {
                return existing;
            }
        }
        try {
            return statsAggregator.aggregate(date);
        } finally {
            if (locked) {
                statsCache.unlock(lockKey);
            }
        }
    }
}
