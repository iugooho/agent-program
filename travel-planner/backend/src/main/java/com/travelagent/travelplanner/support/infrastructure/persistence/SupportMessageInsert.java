package com.travelagent.travelplanner.support.infrastructure.persistence;

/**
 * 插入消息用的参数。
 *
 * <p>客户端传入的幂等键可能为空，此时数据库里存 NULL，唯一索引不参与判重——
 * 这正是我们要的：没有幂等键的重发只能靠内容判断，那就别假装能挡。</p>
 */
public class SupportMessageInsert {

    private Long id;

    private final long conversationId;

    private final long senderId;

    private final String senderRole;

    private final String content;

    private final String contentType;

    private final String clientMsgId;

    /**
     * 构造插入参数。
     *
     * @param conversationId 会话
     * @param senderId 发送人
     * @param senderRole USER / ADMIN
     * @param content 正文（表情消息里存表情 id）
     * @param contentType TEXT / STICKER
     * @param clientMsgId 幂等键，可为空
     */
    public SupportMessageInsert(
            long conversationId,
            long senderId,
            String senderRole,
            String content,
            String contentType,
            String clientMsgId) {
        this.conversationId = conversationId;
        this.senderId = senderId;
        this.senderRole = senderRole;
        this.content = content;
        this.contentType = contentType;
        this.clientMsgId = clientMsgId;
    }

    /**
     * 取主键。
     *
     * @return 主键
     */
    public Long getId() {
        return id;
    }

    /**
     * 回填主键。
     *
     * @param id 主键
     */
    public void setId(Long id) {
        this.id = id;
    }

    /**
     * 取会话主键。
     *
     * @return 会话主键
     */
    public long getConversationId() {
        return conversationId;
    }

    /**
     * 取发送人。
     *
     * @return 发送人主键
     */
    public long getSenderId() {
        return senderId;
    }

    /**
     * 取发送人角色。
     *
     * @return USER 或 ADMIN
     */
    public String getSenderRole() {
        return senderRole;
    }

    /**
     * 取正文。
     *
     * @return 正文
     */
    public String getContent() {
        return content;
    }

    /**
     * 取内容类型。
     *
     * @return TEXT 或 STICKER
     */
    public String getContentType() {
        return contentType;
    }

    /**
     * 取幂等键。
     *
     * @return 幂等键，可能为空
     */
    public String getClientMsgId() {
        return clientMsgId;
    }
}
