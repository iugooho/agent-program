package com.travelagent.travelplanner.profile.infrastructure.persistence;

/**
 * 行为类型计数行。
 *
 * @param eventType 行为类型
 * @param total 次数
 */
public record BehaviorCountRow(String eventType, int total) {
}
