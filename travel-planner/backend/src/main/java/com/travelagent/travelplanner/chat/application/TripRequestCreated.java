package com.travelagent.travelplanner.chat.application;

/**
 * 规划请求已受理的领域事件。
 *
 * <p>B 只负责落库与通道，真正的需求解析属于模块 C。C 就绪后订阅这个事件即可接手，
 * 不需要 B 再改代码；事件里带齐 tripId、会话与原文。</p>
 *
 * @param tripId 请求主键，即 tripId
 * @param conversationId 关联会话
 * @param userId 发起用户
 * @param message 用户原话
 */
public record TripRequestCreated(long tripId, long conversationId, long userId, String message) {
}
