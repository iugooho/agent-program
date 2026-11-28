package com.travelagent.travelplanner.itinerary.api.trip;

import io.swagger.v3.oas.annotations.media.Schema;
/**
 * 导出文件信息与临时下载地址。
 */
@Schema(name = "ExportFileResponse")
public record ExportFileResponse(
        @Schema(description = "文件主键", requiredMode = Schema.RequiredMode.REQUIRED)
        Long id,
        @Schema(description = "类型 WORD/PDF/IMAGE/LONGTEXT", requiredMode = Schema.RequiredMode.REQUIRED)
        String type,
        @Schema(description = "状态", requiredMode = Schema.RequiredMode.REQUIRED)
        String status,
        @Schema(description = "文件名", requiredMode = Schema.RequiredMode.REQUIRED)
        String fileName,
        @Schema(description = "内容类型", requiredMode = Schema.RequiredMode.REQUIRED)
        String contentType,
        @Schema(description = "字节数", requiredMode = Schema.RequiredMode.REQUIRED)
        Long sizeBytes,
        @Schema(description = "存储路径", requiredMode = Schema.RequiredMode.REQUIRED)
        String storagePath,
        @Schema(description = "临时下载地址", requiredMode = Schema.RequiredMode.REQUIRED)
        String downloadUrl,
        @Schema(description = "过期时间", requiredMode = Schema.RequiredMode.REQUIRED)
        String expiresAt,
        @Schema(description = "失败原因", requiredMode = Schema.RequiredMode.REQUIRED)
        String errorMessage) {
}
