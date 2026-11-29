package com.travelagent.travelplanner.agent.api.dto;

import java.time.LocalDateTime;

/**
 * 规划会话在左侧列表里的样子。
 *
 * @param conversationId 会话主键
 * @param threadId 线程号（前端 conversationId），再次进入该会话时原样回传
 * @param tripId 行程标识，取历史与成稿时用
 * @param title 标题（来自首条输入）
 * @param latestRunId 最近一次 run，用来取成稿
 * @param messageCount 消息条数
 * @param lastMessagePreview 最近消息摘要
 * @param lastMessageTime 最近消息时间
 */
public record PlanningSessionView(
        long conversationId,
        String threadId,
        String tripId,
        String title,
        String latestRunId,
        int messageCount,
        String lastMessagePreview,
        LocalDateTime lastMessageTime) {
}
