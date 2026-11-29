package com.travelagent.travelplanner.chat.infrastructure.progress;

import com.travelagent.travelplanner.chat.application.PlanningProgressSource;
import com.travelagent.travelplanner.chat.domain.PlanningProgress;
import com.travelagent.travelplanner.chat.domain.PlanningStage;
import com.travelagent.travelplanner.chat.domain.PlanningStatus;
import com.travelagent.travelplanner.chat.domain.TripRequest;
import com.travelagent.travelplanner.chat.domain.TripRequestRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 基于 trip_requests 的进度占位实现。
 *
 * <p>只报告 B 自己确知的阶段：请求已落库、需求是否已解析。后续五个阶段属于
 * 模块 C/E，这里一律标为「等待中」，不伪造进度；等 planning_tasks 就绪后，
 * 由新实现替换本 Bean 即可。</p>
 */
@Component
public class TripRequestProgressSource implements PlanningProgressSource {

    private final TripRequestRepository tripRequestRepository;

    /**
     * 创建进度数据源。
     *
     * @param tripRequestRepository 规划请求仓储
     */
    public TripRequestProgressSource(TripRequestRepository tripRequestRepository) {
        this.tripRequestRepository = tripRequestRepository;
    }

    @Override
    public Optional<PlanningProgress> progress(long tripId) {
        return tripRequestRepository.findById(tripId).map(this::toProgress);
    }

    private PlanningProgress toProgress(TripRequest trip) {
        if (!trip.parsed()) {
            return PlanningProgress.of(
                    trip.id(),
                    PlanningStage.REQUEST_PARSING,
                    PlanningStatus.RUNNING,
                    "等待智能体解析需求（模块 C）",
                    trip.createTime());
        }
        return PlanningProgress.of(
                trip.id(),
                PlanningStage.TRANSPORT,
                PlanningStatus.WAITING,
                "需求已解析，等待行程编排（模块 C/E）",
                parsedAtOrCreate(trip));
    }

    private LocalDateTime parsedAtOrCreate(TripRequest trip) {
        return trip.parsedAt() == null ? trip.createTime() : trip.parsedAt();
    }
}
