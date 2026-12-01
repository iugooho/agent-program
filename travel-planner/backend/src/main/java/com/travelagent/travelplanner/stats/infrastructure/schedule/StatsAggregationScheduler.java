package com.travelagent.travelplanner.stats.infrastructure.schedule;

import com.travelagent.travelplanner.stats.application.StatsAggregator;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.infrastructure.cache.StatsCache;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 统计聚合定时任务。
 *
 * <p>两天的数据性质不同，所以用两套节奏：</p>
 * <ol>
 *   <li><b>今天</b>：大屏要当天就能看到数，按 {@code app.stats.aggregation-interval}（默认 5 分钟）反复补算；</li>
 *   <li><b>昨天</b>：零点切完之后还要收一次尾（零点前发起、零点后才落库的事件得补进去），
 *       但过了零点数据基本就不再变，所以只在两个时机算——<b>启动后一次</b> +
 *       <b>每天 00:05 一次</b>（{@code app.stats.aggregation-close-cron}）。</li>
 * </ol>
 *
 * <p>以前是「昨天 + 今天」一起每 5 分钟算，等于一天白算 288 次昨天，还会把本地演示数据
 * 反复冲成真实 0。现在昨天一天只算 2 次。</p>
 *
 * <p>用 Redis 锁保证多实例只有一个节点算，聚合器内部先删后插保证重复执行不会翻倍。</p>
 */
@Component
@Order(2)
public class StatsAggregationScheduler implements ApplicationRunner {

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

    /**
     * 启动后补算一次昨天。
     *
     * <p>停机期间跨过了零点时，昨天最后一轮收尾可能没跑到，启动补一次即可。
     * 跑在演示灌入器之后（{@code @Order} 2 &gt; 1），演示行会被 demo 标记保护住。</p>
     *
     * @param args 启动参数
     */
    @Override
    public void run(ApplicationArguments args) {
        runOnce(LocalDate.now().minusDays(1));
    }

    /** 今天：按固定间隔反复补算，现场看到的数字才跟得上。 */
    @Scheduled(
            initialDelayString = "${app.stats.aggregation-initial-delay:60000}",
            fixedDelayString = "${app.stats.aggregation-interval:300000}")
    public void scheduledAggregateToday() {
        runOnce(LocalDate.now());
    }

    /** 昨天：每天 00:05:00 收一次尾，把零点边界上的事件补进昨天（Spring cron 是 6 段，第一个是秒）。 */
    @Scheduled(cron = "${app.stats.aggregation-close-cron:0 5 0 * * *}")
    public void scheduledCloseYesterday() {
        runOnce(LocalDate.now().minusDays(1));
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
