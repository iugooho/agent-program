package com.travelagent.travelplanner.chat.api;

import com.travelagent.travelplanner.chat.domain.PlanningProgress;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 规划进度响应，同时也是 SSE 中 progress / done 事件的数据体。
 *
 * @param tripId 请求主键
 * @param stage 当前阶段枚举名
 * @param stageLabel 当前阶段中文名
 * @param status 当前阶段状态枚举名
 * @param statusLabel 当前阶段状态中文名
 * @param percent 总体进度 0-100
 * @param message 说明
 * @param stages 七个阶段的明细
 * @param updatedAt 快照时间
 */
@Schema(description = "规划进度快照")
public record PlanningProgressResponse(
        long tripId,
        String stage,
        String stageLabel,
        String status,
        String statusLabel,
        int percent,
        String message,
        List<StageView> stages,
        LocalDateTime updatedAt) {

    /**
     * 单个阶段的展示数据。
     *
     * @param stage 阶段枚举名
     * @param stageLabel 阶段中文名
     * @param status 状态枚举名
     * @param statusLabel 状态中文名
     */
    @Schema(description = "单个阶段进度")
    public record StageView(String stage, String stageLabel, String status, String statusLabel) {
    }

    /**
     * 由领域快照转换。
     *
     * @param progress 领域快照
     * @return 响应
     */
    public static PlanningProgressResponse from(PlanningProgress progress) {
        return new PlanningProgressResponse(
                progress.tripId(),
                progress.currentStage().name(),
                progress.currentStage().label(),
                progress.status().name(),
                progress.status().label(),
                progress.percent(),
                progress.message(),
                progress.stages().stream()
                        .map(stage -> new StageView(
                                stage.stage().name(),
                                stage.stage().label(),
                                stage.status().name(),
                                stage.status().label()))
                        .toList(),
                progress.updatedAt());
    }
}
