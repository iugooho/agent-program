package com.travelagent.travelplanner.agent.infrastructure.persistence;

/**
 * 按行程反查到的会话归属：落库成稿时用来确定"这是谁的行程"。
 *
 * @param conversationId 会话主键
 * @param userId 会话所属用户主键
 * @param title 会话标题，用作新建需求记录的原始输入
 */
public record PlanningTripOwner(long conversationId, long userId, String title) {
}
