package com.travelagent.travelplanner.admin.api;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.travelagent.travelplanner.admin.domain.AdminModels.ReviewRecord;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

/**
 * 审核记录项。
 *
 * @param id 主键
 * @param targetType 审核对象类型
 * @param targetId 审核对象主键
 * @param title 标题
 * @param summary 摘要
 * @param status 状态：PENDING / APPROVED / REJECTED
 * @param submitterId 提交人主键
 * @param submitterName 提交人账号
 * @param reviewerId 审核人主键
 * @param reviewerName 审核人账号
 * @param reviewComment 审核意见
 * @param submitTime 提交时间
 * @param reviewTime 审核时间
 */
public record AdminReviewResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String targetType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String targetId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String summary,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long submitterId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String submitterName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long reviewerId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reviewerName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reviewComment,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime submitTime,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime reviewTime) {

    /**
     * 由领域模型转换。
     *
     * @param record 领域模型
     * @return 响应
     */
    public static AdminReviewResponse from(ReviewRecord record) {
        return new AdminReviewResponse(
                record.id(),
                record.targetType(),
                record.targetId(),
                record.title(),
                record.summary(),
                record.status(),
                record.submitterId(),
                record.submitterName(),
                record.reviewerId(),
                record.reviewerName(),
                record.reviewComment(),
                record.submitTime(),
                record.reviewTime());
    }
}
