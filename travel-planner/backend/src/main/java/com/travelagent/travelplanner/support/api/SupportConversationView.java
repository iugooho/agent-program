package com.travelagent.travelplanner.support.api;

import java.time.LocalDateTime;

import com.travelagent.travelplanner.support.infrastructure.persistence.SupportConversationRow;

/**
 * 一个客服会话的摘要（不含消息列表）。
 *
 * @param id 会话主键
 * @param userId 发起用户
 * @param username 用户账号
 * @param nickname 用户昵称
 * @param status OPEN / CLOSED
 * @param assigneeId 接待管理员，未接管时为 null
 * @param assigneeName 接待管理员的显示名，未接管时为 null；用户侧「客服已接入」文案用它
 * @param unreadForUser 用户侧未读
 * @param unreadForAdmin 管理员侧未读
 * @param lastMessageAt 最后一条消息时间
 * @param lastMessage 最后一条消息摘要（表情消息里是表情 id）
 * @param lastMessageType 最后一条消息类型 TEXT / STICKER / SYSTEM
 */
public record SupportConversationView(
        long id,
        long userId,
        String username,
        String nickname,
        String status,
        Long assigneeId,
        String assigneeName,
        int unreadForUser,
        int unreadForAdmin,
        LocalDateTime lastMessageAt,
        String lastMessage,
        String lastMessageType) {

    /**
     * 由数据库行转视图。
     *
     * @param row 数据库行
     * @return 视图
     */
    public static SupportConversationView from(SupportConversationRow row) {
        return new SupportConversationView(
                row.id(),
                row.userId(),
                row.username(),
                row.nickname(),
                row.status(),
                row.assigneeId(),
                row.assigneeName(),
                row.unreadForUser(),
                row.unreadForAdmin(),
                row.lastMessageAt(),
                row.lastMessage(),
                row.lastMessageType());
    }
}
