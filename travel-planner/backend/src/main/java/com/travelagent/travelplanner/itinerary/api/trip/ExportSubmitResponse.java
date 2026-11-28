package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
/**
 * 导出提交结果。
 */
@Schema(name = "ExportSubmitResponse")
public record ExportSubmitResponse(
        @Schema(description = "任务标识", requiredMode = Schema.RequiredMode.REQUIRED)
        String taskId,
        @Schema(description = "文件主键", requiredMode = Schema.RequiredMode.REQUIRED)
        Long fileId,
        @Schema(description = "状态", requiredMode = Schema.RequiredMode.REQUIRED)
        String status,
        @Schema(description = "进度", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer progress) {
}
