package com.travelagent.travelplanner.stats.infrastructure.persistence;

import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 基于 MyBatis 的统计仓储实现。 */
@Repository
public class MyBatisStatsRepository implements StatsRepository {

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
    public List<StatsModels.StepPerf> findStepPerf(LocalDate date, int limit) {
        return statsMapper.findStepPerf(date, StatsModels.DIM_STEP, limit).stream()
                .map(row -> new StatsModels.StepPerf(row.dimKey(), row.cnt(),
                        row.avgMs() == null ? 0 : row.avgMs().intValue()))
                .toList();
    }

    @Override
    @Transactional
    public void replaceDaily(StatsModels.Daily daily) {
        statsMapper.deleteDaily(daily.statDate());
        statsMapper.insertDaily(daily.statDate(), daily.uv(), daily.newUserCnt(), daily.conversationCnt(),
                daily.tripCnt(), daily.exportCnt(), daily.generateCnt(), daily.avgGenerateMs(),
                daily.toolSuccessRate(), daily.degradedCnt(), daily.conversionRate());
    }

    @Override
    @Transactional
    public void replaceRank(LocalDate date, String dimType, List<StatsModels.RankItem> items) {
        statsMapper.deleteRank(date, dimType);
        for (StatsModels.RankItem item : items) {
            statsMapper.insertDim(date, dimType, item.dimKey(), item.cnt(), 0);
        }
    }

    @Override
    @Transactional
    public void replaceStepPerf(LocalDate date, List<StatsModels.StepPerf> items) {
        statsMapper.deleteRank(date, StatsModels.DIM_STEP);
        for (StatsModels.StepPerf item : items) {
            statsMapper.insertDim(date, StatsModels.DIM_STEP, item.stepName(), item.totalCnt(), item.avgMs());
        }
    }

    @Override
    public void insertEvent(StatsModels.Event event) {
        statsMapper.insertEvent(event.eventType(), event.userId(), event.durationMs(),
                event.success(), event.degraded(), event.dimKey());
    }

    @Override
    public int countNewUsers(LocalDateTime start, LocalDateTime end) {
        return statsMapper.countNewUsers(start, end);
    }

    @Override
    public int countActiveUsers(LocalDateTime start, LocalDateTime end) {
        return statsMapper.countActiveUsers(start, end);
    }

    @Override
    public int countEvents(String eventType, LocalDateTime start, LocalDateTime end) {
        return statsMapper.countEvents(eventType, start, end);
    }

    @Override
    public int averageDuration(String eventType, LocalDateTime start, LocalDateTime end) {
        return statsMapper.averageDuration(eventType, start, end);
    }

    @Override
    public int countSuccess(String eventType, LocalDateTime start, LocalDateTime end) {
        return statsMapper.countSuccess(eventType, start, end);
    }

    @Override
    public int countDegraded(String eventType, LocalDateTime start, LocalDateTime end) {
        return statsMapper.countDegraded(eventType, start, end);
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
                        row.avgMs() == null ? 0 : row.avgMs().intValue()))
                .toList();
    }
}
