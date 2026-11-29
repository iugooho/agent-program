package com.travelagent.travelplanner.chat.infrastructure.persistence;

/** trip_requests 插入参数，用于回填自增主键。 */
public class TripRequestInsert {

    private Long id;
    private final long conversationId;
    private final String requestJson;

    /**
     * 构造插入参数。
     *
     * @param conversationId 关联会话
     * @param requestJson 请求原文 JSON
     */
    public TripRequestInsert(long conversationId, String requestJson) {
        this.conversationId = conversationId;
        this.requestJson = requestJson;
    }

    /**
     * 自增主键，插入后由 MyBatis 回填。
     *
     * @return 主键
     */
    public Long getId() {
        return id;
    }

    /**
     * 设置自增主键。
     *
     * @param id 主键
     */
    public void setId(Long id) {
        this.id = id;
    }

    /**
     * 关联会话。
     *
     * @return 会话主键
     */
    public long getConversationId() {
        return conversationId;
    }

    /**
     * 请求原文 JSON。
     *
     * @return JSON 字符串
     */
    public String getRequestJson() {
        return requestJson;
    }
}
