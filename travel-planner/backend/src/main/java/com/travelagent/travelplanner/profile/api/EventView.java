package com.travelagent.travelplanner.profile.api;

import com.travelagent.travelplanner.profile.domain.UserEvent;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

/**
 * 行为事件视图。
 *
 * @param type 行为类型
 * @param label 行为中文名
 * @param targetType 对象类型
 * @param targetId 对象标识
 * @param targetName 对象名称
 * @param dwellMs 停留毫秒
 * @param createTime 落库时间
 */
@Schema(description = "行为事件")
public record EventView(
        String type,
        String label,
        String targetType,
        String targetId,
        String targetName,
        Integer dwellMs,
        LocalDateTime createTime) {

    /**
     * 由领域事件转换。
     *
     * @param event 领域事件
     * @return 视图
     */
    public static EventView from(UserEvent event) {
        return new EventView(
                event.type().name(),
                event.type().label(),
                event.targetType().name(),
                event.targetId(),
                event.targetName(),
                event.dwellMs(),
                event.createTime());
    }
}
