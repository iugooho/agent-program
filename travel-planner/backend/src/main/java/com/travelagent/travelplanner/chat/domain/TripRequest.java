package com.travelagent.travelplanner.chat.domain;

import java.time.LocalDateTime;

/**
 * 一次旅行规划的请求占位。
 *
 * <p>主键即接口里对外暴露的 tripId；请求原文整体存 JSON，解析完成时间由
 * 需求解析模块回写，会话与消息仍然由 {@link Conversation} / {@link ChatMessage} 承担。</p>
 *
 * @param id 请求主键，即 tripId
 * @param conversationId 关联会话
 * @param requestJson 请求原文 JSON
 * @param parsedAt 解析完成时间，未解析时为 null
 * @param createTime 创建时间
 */
public record TripRequest(
        long id,
        long conversationId,
        String requestJson,
        LocalDateTime parsedAt,
        LocalDateTime createTime) {

    /**
     * 判断需求是否已被解析。
     *
     * @return 已解析返回 true
     */
    public boolean parsed() {
        return parsedAt != null;
    }
}
