package com.travelagent.travelplanner.support.api;

import java.time.LocalDateTime;

import com.travelagent.travelplanner.support.infrastructure.persistence.SupportMessageRow;

/**
 * 一条客服消息。
 *
 * @param id 消息主键
 * @param conversationId 会话
 * @param senderId 发送人
 * @param senderRole USER / ADMIN，前端据此决定气泡靠哪边
 * @param content 正文
 * @param contentType 内容类型
 * @param clientMsgId 前端幂等键，前端用它把乐观消息替换成落库消息
 * @param createTime 服务端时间
 */
public record SupportMessageView(
        long id,
        long conversationId,
        long senderId,
        String senderRole,
        String content,
        String contentType,
        String clientMsgId,
        LocalDateTime createTime) {

    /**
     * 由数据库行转视图。
     *
     * @param row 数据库行
     * @return 视图
     */
    public static SupportMessageView from(SupportMessageRow row) {
        return new SupportMessageView(
                row.id(),
                row.conversationId(),
                row.senderId(),
                row.senderRole(),
                row.content(),
                row.contentType(),
                row.clientMsgId(),
                row.createTime());
    }
}
