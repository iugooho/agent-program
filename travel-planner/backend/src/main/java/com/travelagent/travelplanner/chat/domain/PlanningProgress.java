package com.travelagent.travelplanner.chat.domain;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 一次规划请求的进度快照。
 *
 * <p>进度是状态而不是增量：断线重连只需按 tripId 重新订阅，服务端直接推当前快照，
 * 不需要回放历史事件，因此这里不保存事件序列。</p>
 *
 * @param tripId 请求主键，即 tripId
 * @param currentStage 当前阶段
 * @param status 当前阶段状态
 * @param percent 总体进度（0-100）
 * @param message 给用户看的说明
 * @param stages 七个阶段的状态
 * @param updatedAt 快照时间
 */
public record PlanningProgress(
        long tripId,
        PlanningStage currentStage,
        PlanningStatus status,
        int percent,
        String message,
        List<StageState> stages,
        LocalDateTime updatedAt) {

    /** 单个阶段的状态。 */
    public record StageState(PlanningStage stage, PlanningStatus status) {
    }

    /**
     * 规整进度快照，避免越界值与可变列表。
     *
     * @param tripId 请求主键
     * @param currentStage 当前阶段
     * @param status 当前阶段状态
     * @param percent 总体进度
     * @param message 说明
     * @param stages 阶段状态
     * @param updatedAt 快照时间
     */
    public PlanningProgress {
        stages = List.copyOf(stages);
        percent = Math.max(0, Math.min(100, percent));
    }

    /**
     * 按「当前阶段 + 当前状态」推导出完整快照：之前的阶段视为已完成，之后的阶段视为等待。
     *
     * @param tripId 请求主键
     * @param currentStage 当前阶段
     * @param status 当前阶段状态
     * @param message 说明
     * @param updatedAt 快照时间
     * @return 进度快照
     */
    public static PlanningProgress of(
            long tripId,
            PlanningStage currentStage,
            PlanningStatus status,
            String message,
            LocalDateTime updatedAt) {
        List<StageState> states = new ArrayList<>();
        int completed = 0;
        for (PlanningStage stage : PlanningStage.values()) {
            PlanningStatus stageStatus;
            if (stage.ordinal() < currentStage.ordinal()) {
                stageStatus = PlanningStatus.COMPLETED;
                completed++;
            } else if (stage == currentStage) {
                stageStatus = status;
                if (status == PlanningStatus.COMPLETED) {
                    completed++;
                }
            } else {
                stageStatus = PlanningStatus.WAITING;
            }
            states.add(new StageState(stage, stageStatus));
        }
        int total = PlanningStage.values().length;
        // 已完成的阶段按整阶段计入；进行中的阶段按半阶段计入，进度条不会一直停在 0%。
        int percent = completed * 100 / total
                + (status == PlanningStatus.RUNNING ? 100 / (total * 2) : 0);
        return new PlanningProgress(tripId, currentStage, status, percent, message, states, updatedAt);
    }
}
