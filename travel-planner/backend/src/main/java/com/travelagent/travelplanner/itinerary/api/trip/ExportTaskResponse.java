package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
/**
 * 导出任务进度与结果。
 */
@Schema(name = "ExportTaskResponse")
public record ExportTaskResponse(
        @Schema(description = "任务标识", requiredMode = Schema.RequiredMode.REQUIRED)
        String taskId,
        @Schema(description = "关联行程", requiredMode = Schema.RequiredMode.REQUIRED)
        Long itineraryId,
        @Schema(description = "任务类型", requiredMode = Schema.RequiredMode.REQUIRED)
        String taskType,
        @Schema(description = "状态", requiredMode = Schema.RequiredMode.REQUIRED)
        String status,
        @Schema(description = "当前步骤", requiredMode = Schema.RequiredMode.REQUIRED)
        String step,
        @Schema(description = "进度 0-100", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer progress,
        @Schema(description = "进度说明", requiredMode = Schema.RequiredMode.REQUIRED)
        String message,
        @Schema(description = "失败原因", requiredMode = Schema.RequiredMode.REQUIRED)
        String failureReason,
        @Schema(description = "结果文件", requiredMode = Schema.RequiredMode.REQUIRED)
        ExportFileResponse file) {
}
