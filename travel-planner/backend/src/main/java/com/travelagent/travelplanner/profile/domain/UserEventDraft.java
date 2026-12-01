package com.travelagent.travelplanner.profile.domain;

import java.time.LocalDateTime;

/**
 * 写入一条行为事件的参数。
 *
 * @param userId 用户主键
 * @param type 行为类型
 * @param targetType 对象类型
 * @param targetId 对象标识
 * @param targetName 对象名称
 * @param dwellMs 停留时长（毫秒）
 * @param clientTime 客户端发生时间
 */
public record UserEventDraft(
        long userId,
        UserEventType type,
        ProfileTargetType targetType,
        String targetId,
        String targetName,
        Integer dwellMs,
        LocalDateTime clientTime) {
}
