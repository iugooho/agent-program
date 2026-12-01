package com.travelagent.travelplanner.profile.domain;

import java.time.LocalDateTime;

/**
 * 一条用户行为事件。
 *
 * @param id 事件主键
 * @param userId 用户主键
 * @param type 行为类型
 * @param targetType 对象类型
 * @param targetId 对象标识
 * @param targetName 对象名称，可为空
 * @param dwellMs 停留时长（毫秒），仅 DWELL 事件有值
 * @param clientTime 客户端发生时间
 * @param createTime 服务端落库时间
 */
public record UserEvent(
        long id,
        long userId,
        UserEventType type,
        ProfileTargetType targetType,
        String targetId,
        String targetName,
        Integer dwellMs,
        LocalDateTime clientTime,
        LocalDateTime createTime) {
}
