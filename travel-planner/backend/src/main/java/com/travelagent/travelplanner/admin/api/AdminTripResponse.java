package com.travelagent.travelplanner.admin.api;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.travelagent.travelplanner.admin.domain.AdminModels.AdminTrip;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

/**
 * 后台行程列表项。
 *
 * @param id 行程主键
 * @param ownerId 所属用户主键
 * @param ownerName 所属用户账号
 * @param mode 生成模式
 * @param payloadSize 行程报文字符数，列表里用它替代整段报文
 * @param createTime 创建时间
 * @param updateTime 更新时间
 */
public record AdminTripResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long ownerId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String ownerName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String mode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long payloadSize,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime createTime,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime updateTime) {

    /**
     * 由领域模型转换。
     *
     * @param trip 领域模型
     * @return 响应
     */
    public static AdminTripResponse from(AdminTrip trip) {
        return new AdminTripResponse(
                trip.id(),
                trip.ownerId(),
                trip.ownerName(),
                trip.mode(),
                trip.payloadSize(),
                trip.createTime(),
                trip.updateTime());
    }
}
