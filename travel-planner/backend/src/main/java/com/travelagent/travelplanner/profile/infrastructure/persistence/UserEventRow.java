package com.travelagent.travelplanner.profile.infrastructure.persistence;

import java.time.LocalDateTime;

/**
 * user_events 查询行。
 *
 * @param id 事件主键
 * @param userId 用户主键
 * @param eventType 行为类型
 * @param targetType 对象类型
 * @param targetId 对象标识
 * @param targetName 对象名称
 * @param dwellMs 停留毫秒
 * @param clientTime 客户端时间
 * @param createTime 落库时间
 */
public record UserEventRow(
        long id,
        long userId,
        String eventType,
        String targetType,
        String targetId,
        String targetName,
        Integer dwellMs,
        LocalDateTime clientTime,
        LocalDateTime createTime) {
}
