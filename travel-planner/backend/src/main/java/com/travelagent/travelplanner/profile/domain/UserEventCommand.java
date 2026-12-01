package com.travelagent.travelplanner.profile.domain;

import java.time.LocalDateTime;

/**
 * 上报一条行为事件的命令。
 *
 * @param type 行为类型
 * @param targetType 对象类型
 * @param targetId 对象标识
 * @param targetName 对象名称
 * @param dwellMs 停留毫秒
 * @param clientTime 客户端时间
 */
public record UserEventCommand(
        String type,
        String targetType,
        String targetId,
        String targetName,
        Integer dwellMs,
        LocalDateTime clientTime) {
}
