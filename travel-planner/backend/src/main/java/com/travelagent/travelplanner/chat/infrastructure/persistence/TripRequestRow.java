package com.travelagent.travelplanner.chat.infrastructure.persistence;

import java.time.LocalDateTime;

/**
 * trip_requests 查询行。
 *
 * @param id 请求主键
 * @param conversationId 关联会话
 * @param requestJson 请求原文 JSON
 * @param parsedAt 解析完成时间
 * @param createTime 创建时间
 */
public record TripRequestRow(
        long id,
        long conversationId,
        String requestJson,
        LocalDateTime parsedAt,
        LocalDateTime createTime) {
}
