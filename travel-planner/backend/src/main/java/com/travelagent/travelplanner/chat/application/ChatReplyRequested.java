package com.travelagent.travelplanner.chat.application;

/**
 * 请求生成一条助手回复。
 *
 * <p>在发送消息的事务提交后发布，保证模型读到的消息一定已经落库。
 * 事件里带上发起请求的用户与 requestId，异步生成线程写日志时才能和这次请求对上。</p>
 *
 * @param conversationId 会话主键
 * @param replyMessageId 助手消息主键
 * @param userId 发起这次发送的用户
 * @param requestId 发起这次发送的请求 ID，可为空
 */
public record ChatReplyRequested(
        long conversationId, long replyMessageId, long userId, String requestId) {
}
