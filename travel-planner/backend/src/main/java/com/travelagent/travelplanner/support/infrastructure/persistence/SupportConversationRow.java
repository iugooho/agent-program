package com.travelagent.travelplanner.support.infrastructure.persistence;

import java.time.LocalDateTime;

/**
 * support_conversation 的一行。
 *
 * <p>与领域对象分开：Mapper 按列取值，领域对象只放业务用得上的字段，
 * 中间多一层比让 SQL 直接拼业务对象好改。</p>
 *
 * @param id 主键
 * @param userId 发起会话的用户
 * @param assigneeId 接待的管理员，未接管时为 null
 * @param status OPEN / CLOSED
 * @param lastMessageAt 最后一条消息时间
 * @param unreadForUser 用户侧未读数
 * @param unreadForAdmin 管理员侧未读数
 * @param createTime 创建时间
 * @param username 用户账号，列表联查带出
 * @param nickname 用户昵称
 * @param assigneeName 接待管理员的显示名，未接管时为 null
 * @param lastMessage 最后一条消息摘要
 * @param lastMessageType 最后一条消息的类型，列表据此把表情显示成「[点赞]」
 */
public record SupportConversationRow(
        long id,
        long userId,
        Long assigneeId,
        String status,
        LocalDateTime lastMessageAt,
        int unreadForUser,
        int unreadForAdmin,
        LocalDateTime createTime,
        String username,
        String nickname,
        String assigneeName,
        String lastMessage,
        String lastMessageType) {
}
