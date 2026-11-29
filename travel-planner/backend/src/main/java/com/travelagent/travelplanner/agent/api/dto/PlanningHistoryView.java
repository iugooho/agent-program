package com.travelagent.travelplanner.agent.api.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 规划会话历史：重进会话时恢复整屏对话所需的最小集合。
 *
 * @param conversationId 会话主键，0 表示还没有会话（首次进入）
 * @param tripId 行程标识
 * @param latestRunId 最近一次 run，前端拿它去取成稿；没有则 null
 * @param messages 消息，按时间正序
 */
public record PlanningHistoryView(
        long conversationId,
        String tripId,
        String latestRunId,
        List<PlanningMessageView> messages) {

    /**
     * 单条历史消息。
     *
     * @param id 消息主键
     * @param role USER / ASSISTANT
     * @param content 内容
     * @param status COMPLETED / FAILED 等
     * @param createTime 创建时间
     */
    public record PlanningMessageView(
            long id,
            String role,
            String content,
            String status,
            LocalDateTime createTime) {
    }
}
