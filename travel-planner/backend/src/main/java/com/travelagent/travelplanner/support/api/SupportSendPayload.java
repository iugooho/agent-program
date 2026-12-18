package com.travelagent.travelplanner.support.api;

/**
 * 通过 STOMP 发消息的载荷。
 *
 * <p>不含 senderId：发送人一律从握手时写进 session 的属性取。请求体里能带身份，
 * 就等于允许任何登录用户冒充别人说话。</p>
 *
 * @param conversationId 会话，用户首次发送可为空（服务端用自己的进行中会话）
 * @param content 正文；{@code contentType=STICKER} 时存表情 id，不存图片地址
 * @param contentType TEXT / STICKER，为空按 TEXT 处理
 * @param clientMsgId 前端生成的幂等键，断线重发时保持不变
 */
public record SupportSendPayload(
        Long conversationId,
        String content,
        String contentType,
        String clientMsgId) {
}
