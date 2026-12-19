package com.travelagent.travelplanner.stats.infrastructure.persistence;

import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 基于 MyBatis 的统计仓储实现。 */
@Repository
public class MyBatisStatsRepository implements StatsRepository {

    private static final Logger log = LoggerFactory.getLogger(MyBatisStatsRepository.class);

    private final StatsMapper statsMapper;

    /**
     * 创建仓储。
     *
     * @param statsMapper 统计 Mapper
     */
    public MyBatisStatsRepository(StatsMapper statsMapper) {
        this.statsMapper = statsMapper;
    }

    @Override
    public StatsModels.Daily findDaily(LocalDate date) {
        StatsRows.DailyRow row = statsMapper.findDaily(date);
        if (row == null) {
            return null;
        }
        return new StatsModels.Daily(row.statDate(), row.uv(), row.newUserCnt(), row.conversationCnt(),
                row.tripCnt(), row.exportCnt(), row.generateCnt(), row.avgGenerateMs(),
                row.toolSuccessRate(), row.degradedCnt(), row.conversionRate());
    }

    @Override
    public boolean isDemo(LocalDate date) {
        Integer flag = statsMapper.findDemoFlag(date);
        return flag != null && flag == 1;
    }

    @Override
    public void markDemo(LocalDate date) {
        statsMapper.markDemo(date);
    }

    @Override
    public List<StatsModels.TrendPoint> findTrend(LocalDate from, LocalDate to) {
        return statsMapper.findTrend(from, to).stream()
                .map(row -> new StatsModels.TrendPoint(row.statDate(), row.uv(), row.conversationCnt(),
                        row.tripCnt(), row.exportCnt(), row.conversionRate()))
                .toList();
    }

    @Override
    public List<StatsModels.RankItem> findRank(LocalDate date, String dimType, int limit) {
        return statsMapper.findRank(date, dimType, limit).stream()
                .map(row -> new StatsModels.RankItem(row.dimKey(), row.cnt()))
                .toList();
    }

    @Override
    public List<StatsModels.RankItem> findRankRange(LocalDate from, LocalDate to, String dimType, int limit) {
        return statsMapper.findRankRange(from, to, dimType, limit).stream()
                .map(row -> new StatsModels.RankItem(row.dimKey(), row.cnt()))
                .toList();
    }

    @Override
    public List<StatsModels.StepPerf> findStepPerf(LocalDate date, int limit) {
        return statsMapper.findStepPerf(date, StatsModels.DIM_STEP, limit).stream()
                .map(row -> new StatsModels.StepPerf(row.dimKey(), row.cnt(),
                        row.avgMs() == null ? 0.0 : Math.round(row.avgMs()) / 10.0))
                .toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void replaceDaily(StatsModels.Daily daily) {
        statsMapper.deleteDaily(daily.statDate());
        statsMapper.insertDaily(daily.statDate(), daily.uv(), daily.newUserCnt(), daily.conversationCnt(),
                daily.tripCnt(), daily.exportCnt(), daily.generateCnt(), daily.avgGenerateMs(),
                daily.toolSuccessRate(), daily.degradedCnt(), daily.conversionRate());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void replaceRank(LocalDate date, String dimType, List<StatsModels.RankItem> items) {
        statsMapper.deleteRank(date, dimType);
        for (StatsModels.RankItem item : items) {
            statsMapper.insertDim(date, dimType, item.dimKey(), item.cnt(), 0);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void replaceStepPerf(LocalDate date, List<StatsModels.StepPerf> items) {
        statsMapper.deleteRank(date, StatsModels.DIM_STEP);
        for (StatsModels.StepPerf item : items) {
            statsMapper.insertDim(date, StatsModels.DIM_STEP, item.stepName(), item.totalCnt(),
                    (int) Math.round(item.avgMs() * 10));
        }
    }

    @Override
    public void insertEvent(StatsModels.Event event) {
        try {
            statsMapper.insertEvent(event.eventId(), event.eventType(), event.userId(),
                    event.durationMs(), event.success(), event.degraded(), event.dimKey(),
                    event.reasonCode(), event.reasonText(), event.errorCode(), event.source(),
                    event.fallbackAction(), event.runId(), event.tripId(), event.requestId(),
                    event.attempt());
        } catch (DuplicateKeyException exception) {
            // MQ 重投、或投递超时后本地兜底又写了一次：这条埋点已经落过库，跳过即可，不能算两次
            log.debug("重复埋点已忽略：eventId={}，type={}", event.eventId(), event.eventType());
        }
    }

    @Override
    public void insertEvents(List<StatsModels.Event> events) {
        if (events == null || events.isEmpty()) {
            return;
        }
        try {
            statsMapper.insertEvents(events);
        } catch (DuplicateKeyException exception) {
            // 多值 INSERT 是一条语句：批里只要有一条 event_id 撞了，整条就失败。
            // 这时退化成逐条写，重复的按幂等忽略、其余照常落库——宁可慢，不能整批丢。
            log.debug("批量埋点撞到重复（共 {} 条），退化为逐条写入：{}", events.size(), exception.getMessage());
            events.forEach(this::insertEvent);
        }
    }

    @Override
    public List<StatsModels.EventSummary> summarizeEvents(LocalDateTime start, LocalDateTime end) {
        return statsMapper.summarizeEvents(start, end).stream()
                .map(row -> new StatsModels.EventSummary(row.eventType(), (int) row.totalCnt(),
                        (int) row.successCnt(), (int) row.degradedCnt(),
                        row.avgMs() == null ? null : (int) Math.round(row.avgMs())))
                .toList();
    }

    @Override
    public StatsModels.UserSummary summarizeUsers(LocalDateTime start, LocalDateTime end) {
        StatsRows.UserSummaryRow row = statsMapper.summarizeUsers(start, end);
        if (row == null) {
            return new StatsModels.UserSummary(0, 0);
        }
        return new StatsModels.UserSummary((int) row.newUserCnt(), (int) row.activeUserCnt());
    }

    @Override
    public List<StatsModels.RankItem> rankEvents(
            String eventType, LocalDateTime start, LocalDateTime end, int limit) {
        return statsMapper.rankEvents(eventType, start, end, limit).stream()
                .map(row -> new StatsModels.RankItem(row.dimKey(), row.cnt()))
                .toList();
    }

    @Override
    public List<StatsModels.StepPerf> stepPerf(LocalDateTime start, LocalDateTime end, int limit) {
        return statsMapper.stepPerf(start, end, limit).stream()
                .map(row -> new StatsModels.StepPerf(row.dimKey(), row.cnt(),
                        row.avgMs() == null ? 0.0 : Math.round(row.avgMs()) / 10.0))
                .toList();
    }
}
