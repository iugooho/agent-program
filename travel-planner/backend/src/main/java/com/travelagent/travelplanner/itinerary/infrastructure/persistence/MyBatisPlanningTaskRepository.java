package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import com.travelagent.travelplanner.itinerary.application.engine.PlanningTaskRepository;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTask;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTaskStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTaskType;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * 基于 MyBatis 的规划任务仓储。
 *
 * <p>任务表支撑异步规划与导出任务的进度上报，前端可通过任务标识轮询或重连 SSE。</p>
 */
@Repository
public class MyBatisPlanningTaskRepository implements PlanningTaskRepository {

    private final PlanningTaskMapper mapper;

    /**
     * 创建任务仓储。
     *
     * @param mapper 任务 Mapper
     */
    public MyBatisPlanningTaskRepository(PlanningTaskMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public PlanningTask insert(PlanningTask task) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("taskId", task.taskId());
        row.put("itineraryId", task.itineraryId());
        row.put("ownerId", task.ownerId());
        row.put("taskType", task.type().name());
        row.put("status", task.status().name());
        row.put("step", task.step());
        row.put("progress", task.progress());
        row.put("message", task.message());
        row.put("payloadJson", null);
        mapper.insert(row);
        return findByTaskId(task.taskId())
                .orElseThrow(() -> new IllegalStateException("任务保存后未能查询到"));
    }

    @Override
    public Optional<PlanningTask> findByTaskId(String taskId) {
        return Optional.ofNullable(mapper.findByTaskId(taskId)).map(this::toDomain);
    }

    @Override
    public void updateProgress(
            String taskId,
            String step,
            int progress,
            PlanningTaskStatus status,
            String message,
            Long resultItineraryId,
            String failureReason) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("taskId", taskId);
        row.put("step", step);
        row.put("progress", progress);
        row.put("status", status.name());
        row.put("message", message);
        row.put("resultItineraryId", resultItineraryId);
        row.put("failureReason", failureReason);
        mapper.updateProgress(row);
    }

    private PlanningTask toDomain(PlanningTaskRow row) {
        return new PlanningTask(
                row.id(),
                row.taskId(),
                row.itineraryId(),
                row.ownerId(),
                parseType(row.taskType()),
                parseStatus(row.status()),
                row.step(),
                row.progress(),
                row.message(),
                row.resultItineraryId(),
                row.failureReason(),
                row.createTime(),
                row.updateTime());
    }

    private PlanningTaskType parseType(String text) {
        if (text == null || text.isBlank()) {
            return PlanningTaskType.PLAN;
        }
        try {
            return PlanningTaskType.valueOf(text);
        } catch (IllegalArgumentException exception) {
            return PlanningTaskType.PLAN;
        }
    }

    private PlanningTaskStatus parseStatus(String text) {
        if (text == null || text.isBlank()) {
            return PlanningTaskStatus.PENDING;
        }
        try {
            return PlanningTaskStatus.valueOf(text);
        } catch (IllegalArgumentException exception) {
            return PlanningTaskStatus.PENDING;
        }
    }
}
