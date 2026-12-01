package com.travelagent.travelplanner.admin.api;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.travelagent.travelplanner.admin.domain.AdminModels.AdminTripDetail;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

/**
 * 后台行程详情：带原始请求与行程报文。
 *
 * @param id 行程主键
 * @param ownerId 所属用户主键
 * @param ownerName 所属用户账号
 * @param mode 生成模式
 * @param departmentId 所属部门，可为空
 * @param requestPayload 原始请求报文
 * @param itineraryPayload 行程报文
 * @param createTime 创建时间
 * @param updateTime 更新时间
 */
public record AdminTripDetailResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long ownerId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String ownerName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String mode,
        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED) Long departmentId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String requestPayload,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String itineraryPayload,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime createTime,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime updateTime) {

    /**
     * 由领域模型转换。
     *
     * @param detail 领域模型
     * @return 响应
     */
    public static AdminTripDetailResponse from(AdminTripDetail detail) {
        return new AdminTripDetailResponse(
                detail.id(),
                detail.ownerId(),
                detail.ownerName(),
                detail.mode(),
                detail.departmentId(),
                detail.requestPayload(),
                detail.itineraryPayload(),
                detail.createTime(),
                detail.updateTime());
    }
}
