package com.travelagent.travelplanner.support.infrastructure.persistence;

import java.time.LocalDateTime;

/**
 * support_message 的一行。
 *
 * @param id 主键
 * @param conversationId 所属会话
 * @param senderId 发送人
 * @param senderRole USER / ADMIN
 * @param content 正文
 * @param contentType TEXT（当前只存文本）
 * @param clientMsgId 前端生成的幂等键
 * @param createTime 发送时间（服务端时间）
 */
public record SupportMessageRow(
        long id,
        long conversationId,
        long senderId,
        String senderRole,
        String content,
        String contentType,
        String clientMsgId,
        LocalDateTime createTime) {
}
