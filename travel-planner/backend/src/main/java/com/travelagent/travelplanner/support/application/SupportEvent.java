package com.travelagent.travelplanner.support.application;

import java.time.Instant;
import java.util.UUID;

import com.travelagent.travelplanner.support.api.SupportConversationView;
import com.travelagent.travelplanner.support.api.SupportMessageView;

/**
 * 一条客服会话事件：新消息、接入、退出都走这一个壳子。
 *
 * <p>为什么带上一整条消息和整份会话摘要，而不是只带 id 让消费端回查：
 * 消费端要做的事就是"把这几个对象推给本机连接"，回查数据库只会让推送多等一次
 * SQL，还会在事务刚提交时读到脏数据。事件里直接带快照，消费端零查询。</p>
 *
 * @param eventId 事件唯一标识，消费端据此去重
 * @param type 事件类型，见常量
 * @param conversationId 会话
 * @param userId 会话所属用户：推给他
 * @param adminId 操作的管理员，用户侧事件为空
 * @param adminName 管理员显示名，用户侧提示文案里要用
 * @param message 已落库的消息（含系统提示），推送主体
 * @param conversation 会话摘要快照，管理端列表据此刷新未读与排序
 * @param occurredAt 发生时间，UTC
 */
public record SupportEvent(
        String eventId,
        String type,
        long conversationId,
        long userId,
        Long adminId,
        String adminName,
        SupportMessageView message,
        SupportConversationView conversation,
        Instant occurredAt) {

    /** 一条新消息。 */
    public static final String TYPE_MESSAGE = "MESSAGE";

    /** 管理员接入会话。 */
    public static final String TYPE_CLAIMED = "CLAIMED";

    /** 管理员结束会话。 */
    public static final String TYPE_CLOSED = "CLOSED";

    /** 管理员退出接待，会话仍进行中，可以再被接入。 */
    public static final String TYPE_RELEASED = "RELEASED";

    /**
     * 新消息事件。
     *
     * @param conversationId 会话
     * @param userId 会话所属用户
     * @param adminId 发送的管理员，用户发消息时为空
     * @param adminName 管理员显示名
     * @param message 已落库的消息
     * @param conversation 会话摘要
     * @return 事件
     */
    public static SupportEvent message(long conversationId,
                                       long userId,
                                       Long adminId,
                                       String adminName,
                                       SupportMessageView message,
                                       SupportConversationView conversation) {
        return new SupportEvent(UUID.randomUUID().toString(), TYPE_MESSAGE, conversationId, userId,
                adminId, adminName, message, conversation, Instant.now());
    }

    /**
     * 接入事件。
     *
     * @param conversationId 会话
     * @param userId 会话所属用户
     * @param adminId 接入的管理员
     * @param adminName 管理员显示名
     * @param notice 已落库的系统提示消息
     * @param conversation 会话摘要
     * @return 事件
     */
    public static SupportEvent claimed(long conversationId,
                                       long userId,
                                       long adminId,
                                       String adminName,
                                       SupportMessageView notice,
                                       SupportConversationView conversation) {
        return new SupportEvent(UUID.randomUUID().toString(), TYPE_CLAIMED, conversationId, userId,
                adminId, adminName, notice, conversation, Instant.now());
    }

    /**
     * 退出事件。
     *
     * @param conversationId 会话
     * @param userId 会话所属用户
     * @param adminId 结束会话的管理员
     * @param adminName 管理员显示名
     * @param notice 已落库的系统提示消息
     * @param conversation 会话摘要
     * @return 事件
     */
    public static SupportEvent closed(long conversationId,
                                      long userId,
                                      long adminId,
                                      String adminName,
                                      SupportMessageView notice,
                                      SupportConversationView conversation) {
        return new SupportEvent(UUID.randomUUID().toString(), TYPE_CLOSED, conversationId, userId,
                adminId, adminName, notice, conversation, Instant.now());
    }

    /**
     * 退出接待事件：会话还在，只是没人接待，等下一次接入。
     *
     * @param conversationId 会话
     * @param userId 会话所属用户
     * @param adminId 退出的管理员
     * @param adminName 管理员显示名
     * @param notice 已落库的系统提示消息
     * @param conversation 会话摘要
     * @return 事件
     */
    public static SupportEvent released(long conversationId,
                                        long userId,
                                        long adminId,
                                        String adminName,
                                        SupportMessageView notice,
                                        SupportConversationView conversation) {
        return new SupportEvent(UUID.randomUUID().toString(), TYPE_RELEASED, conversationId, userId,
                adminId, adminName, notice, conversation, Instant.now());
    }

    /**
     * 对应的 MQ 路由键。
     *
     * @return routing key
     */
    public String routingKey() {
        return switch (type) {
            case TYPE_CLAIMED -> "support.claimed";
            case TYPE_CLOSED -> "support.closed";
            case TYPE_RELEASED -> "support.released";
            default -> "support.message";
        };
    }
}
