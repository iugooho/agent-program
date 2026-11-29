package com.travelagent.travelplanner.tool.application;

/**
 * 一次工具调用的上下文。
 *
 * <p>可变对象：{@code toolCallId} 在落库后回填，用于把同一次调用的
 * {@code tool_calls} 与 {@code source_evidences} 关联起来，
 * 满足需求文档"同事务提交、保证可审计"的要求。</p>
 */
public final class ToolInvocationContext {

    private final Long userId;
    private final String toolName;
    private final Long conversationId;
    private final Long messageId;
    private Long toolCallId;

    /**
     * 构造调用上下文。
     *
     * @param userId 调用者主键，可为空（系统内部调用）
     * @param toolName 工具名
     * @param conversationId 会话主键，可为空
     * @param messageId 消息主键，可为空
     */
    public ToolInvocationContext(Long userId, String toolName, Long conversationId, Long messageId) {
        this.userId = userId;
        this.toolName = toolName;
        this.conversationId = conversationId;
        this.messageId = messageId;
    }

    /**
     * 创建面向某个登录用户的上下文。
     *
     * @param userId 用户主键
     * @param toolName 工具名
     * @return 上下文
     */
    public static ToolInvocationContext ofUser(long userId, String toolName) {
        return new ToolInvocationContext(userId, toolName, null, null);
    }

    /**
     * 创建挂在会话消息上的上下文。
     *
     * @param userId 用户主键
     * @param toolName 工具名
     * @param conversationId 会话主键
     * @param messageId 消息主键
     * @return 上下文
     */
    public static ToolInvocationContext ofMessage(
            long userId, String toolName, Long conversationId, Long messageId) {
        return new ToolInvocationContext(userId, toolName, conversationId, messageId);
    }

    /**
     * 调用者主键。
     *
     * @return 用户主键，可为空
     */
    public Long userId() {
        return userId;
    }

    /**
     * 工具名。
     *
     * @return 工具名
     */
    public String toolName() {
        return toolName;
    }

    /**
     * 会话主键。
     *
     * @return 会话主键，可为空
     */
    public Long conversationId() {
        return conversationId;
    }

    /**
     * 消息主键。
     *
     * @return 消息主键，可为空
     */
    public Long messageId() {
        return messageId;
    }

    /**
     * 工具调用记录主键。
     *
     * @return 主键，落库前为 null
     */
    public Long toolCallId() {
        return toolCallId;
    }

    /**
     * 回填工具调用记录主键。
     *
     * @param toolCallId 主键
     */
    void attachToolCallId(Long toolCallId) {
        this.toolCallId = toolCallId;
    }
}
