package com.travelagent.travelplanner.support.application;

import java.util.Map;

import com.travelagent.travelplanner.support.api.SupportConversationView;
import com.travelagent.travelplanner.support.api.SupportMessageView;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * 客服消息的实时推送。
 *
 * <p>用显式主题而不是 {@code /user/queue}：握手阶段只往 session 属性里写了用户 id，
 * 没有 Principal，Spring 的 user destination 认不出「你是谁」。显式主题
 * {@code /topic/support/user/{userId}} 配合订阅拦截器校验同一个人，效果一样，链路更好排查。</p>
 *
 * <p>管理端另有一个 {@code /topic/support/admin}：有新消息就推一条会话摘要过去，
 * 后台列表据此刷新未读与排序，不用轮询。</p>
 */
@Component
public class SupportRealtimePublisher {

    /** 用户主题前缀。 */
    public static final String USER_TOPIC_PREFIX = "/topic/support/user/";

    /** 管理端主题。 */
    public static final String ADMIN_TOPIC = "/topic/support/admin";

    private final SimpMessagingTemplate messagingTemplate;

    /**
     * 构造推送器。
     *
     * @param messagingTemplate STOMP 推送模板
     */
    public SupportRealtimePublisher(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    /**
     * 把消息推给会话所属用户（同一个人的多个标签页都会收到）。
     *
     * @param userId 用户主键
     * @param message 消息
     */
    public void pushToUser(long userId, SupportMessageView message) {
        messagingTemplate.convertAndSend(USER_TOPIC_PREFIX + userId, message);
    }

    /**
     * 把会话摘要推给所有在线管理员。
     *
     * @param conversation 会话摘要
     */
    public void pushToAdmins(SupportConversationView conversation) {
        messagingTemplate.convertAndSend(ADMIN_TOPIC, conversation);
    }

    /**
     * 把一条新消息推给所有在线管理员。
     *
     * <p>管理员这边有两个东西要更新：列表里的未读与排序（走 {@link #pushToAdmins}），
     * 以及正在看的那条会话的消息流。只推会话摘要的话，管理员得手动刷新才能看到新消息，
     * 自己刚发出去的那条也回显不出来——所以消息本身也要推一份到管理端主题。</p>
     *
     * @param message 消息
     */
    public void pushMessageToAdmins(SupportMessageView message) {
        messagingTemplate.convertAndSend(ADMIN_TOPIC, message);
    }

    /**
     * 把一条客服事件推给本机所有相关连接。
     *
     * <p>进程内直推和 MQ 消费端都调这一个入口：谁投递不重要，
     * 最终都是"给这个用户推一条、给所有在线管理员推一条、再刷一次会话摘要"。</p>
     *
     * @param event 客服事件
     */
    public void apply(SupportEvent event) {
        if (event == null) {
            return;
        }
        if (event.message() != null) {
            messagingTemplate.convertAndSend(USER_TOPIC_PREFIX + event.userId(), event.message());
        }
        if (event.conversation() != null) {
            // 用户侧也要一份会话摘要：靠它把「等待客服接入」换成「客服已接入」，
            // 光有系统消息那一行小字，状态条会一直挂在那里
            messagingTemplate.convertAndSend(USER_TOPIC_PREFIX + event.userId(), event.conversation());
            messagingTemplate.convertAndSend(ADMIN_TOPIC, event.conversation());
        }
        if (event.message() != null) {
            messagingTemplate.convertAndSend(ADMIN_TOPIC, event.message());
        }
    }

    /**
     * 把一条错误提示回给发送人。
     *
     * <p>不用 STOMP 的 ERROR 帧：默认的 SimpleBroker 不会把 {@code @MessageMapping}
     * 里抛出的异常转成 ERROR 帧发给客户端，前端只会看到「发出去了但没反应」。
     * 走同一个用户主题，前端按 {@code error} 字段识别，比配一套错误通道省事。</p>
     *
     * @param userId 发送人
     * @param message 给用户看的文案
     */
    public void pushError(long userId, String message) {
        messagingTemplate.convertAndSend(USER_TOPIC_PREFIX + userId, Map.of("error", message));
    }
}
