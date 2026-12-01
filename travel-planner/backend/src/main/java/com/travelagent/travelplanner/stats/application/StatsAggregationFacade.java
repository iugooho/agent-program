package com.travelagent.travelplanner.stats.application;

import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import com.travelagent.travelplanner.stats.infrastructure.cache.StatsCache;
import java.time.LocalDate;
import org.springframework.stereotype.Service;

/** 手动聚合入口：接口层调它补数，与定时任务共用同一把 Redis 锁。 */
@Service
public class StatsAggregationFacade {

    /** 抢锁最多尝试 5 次，共约 1 秒。 */
    private static final int LOCK_ATTEMPTS = 5;

    private static final long LOCK_RETRY_MILLIS = 200L;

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
        boolean locked = acquireLock(lockKey);
        if (!locked) {
            StatsModels.Daily existing = statsRepository.findDaily(date);
            if (existing != null) {
                return existing;
            }
            // 抢不到锁又没有旧值：只算不写。写入是「先删后插」，两个线程同时写会撞唯一键，
            // 因此无锁时连写都不能做，只把算出来的数字返回给接口
            return statsAggregator.compute(date).daily();
        }
        try {
            return statsAggregator.aggregate(date);
        } finally {
            statsCache.unlock(lockKey);
        }
    }

    /**
     * 抢聚合锁：别的实例正在算时最多等 1 秒，超时就退回只读路径，避免接口长时间挂着。
     *
     * @param lockKey 锁键
     * @return true 表示抢到
     */
    private boolean acquireLock(String lockKey) {
        for (int attempt = 0; attempt < LOCK_ATTEMPTS; attempt++) {
            if (statsCache.tryLock(lockKey)) {
                return true;
            }
            try {
                Thread.sleep(LOCK_RETRY_MILLIS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }
}
