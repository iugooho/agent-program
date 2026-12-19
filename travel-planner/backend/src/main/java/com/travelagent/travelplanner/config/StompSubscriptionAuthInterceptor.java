package com.travelagent.travelplanner.config;

import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

/**
 * 订阅级授权：{@code /topic/stats/**} 只有管理员能订，客服主题按「谁的频道谁订」判断。
 *
 * <p>握手拦截器只能证明「你是某个登录用户」，这一层再判断「你能不能看这个主题」。
 * 大屏在 REST 侧要求 ADMIN / SUPER_ADMIN 加 {@code admin.console.access}，推送不应该比接口更宽松。
 * 普通用户订阅被拒时，Spring 会给客户端回一帧 ERROR，前端退回轮询。</p>
 *
 * <p>另外，SimpleBroker 会把客户端直接 SEND 到 {@code /topic/**} 的帧原样广播给所有订阅者
 * （它不区分消息是服务端发的还是客户端发的）。这里只放行客户端发往应用前缀 {@code /app/}
 * 的消息，其余 SEND 一律拒绝，防止任何已登录用户伪造客服工作台 / 统计大屏的推送。</p>
 */
@Component
public class StompSubscriptionAuthInterceptor implements ChannelInterceptor {

    private static final Logger log = LoggerFactory.getLogger(StompSubscriptionAuthInterceptor.class);

    /** 后台统计主题前缀，需要管理员角色才能订阅。 */
    public static final String ADMIN_TOPIC_PREFIX = "/topic/stats";

    /** 用户客服主题前缀：{@code /topic/support/user/{userId}}，只能订自己的。 */
    public static final String SUPPORT_USER_TOPIC_PREFIX = "/topic/support/user/";

    /** 客服工作台主题：新消息与会话变更广播，只有管理员能订。 */
    public static final String SUPPORT_ADMIN_TOPIC = "/topic/support/admin";

    /** 允许订阅后台主题的角色。 */
    private static final Set<String> ADMIN_ROLES = Set.of("ADMIN", "SUPER_ADMIN");

    /** 客户端允许发送的应用前缀：只有走 @MessageMapping 的消息才能由客户端发起。 */
    private static final String APP_DESTINATION_PREFIX = "/app/";

    private final boolean authEnabled;

    /**
     * 创建拦截器。
     *
     * @param authEnabled 是否开启鉴权，和握手拦截器共用同一个开关
     */
    public StompSubscriptionAuthInterceptor(@Value("${app.ws.auth-enabled:true}") boolean authEnabled) {
        this.authEnabled = authEnabled;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor != null && accessor.getCommand() == StompCommand.SEND) {
            String destination = accessor.getDestination();
            if (destination == null || !destination.startsWith(APP_DESTINATION_PREFIX)) {
                log.warn("拒绝客户端直接向代理主题发送帧：{}", destination);
                throw new MessagingException("不允许直接向该目的地址发送消息：" + destination);
            }
            return message;
        }
        if (!authEnabled) {
            return message;
        }
        if (accessor == null || accessor.getCommand() != StompCommand.SUBSCRIBE) {
            return message;
        }
        String destination = accessor.getDestination();
        if (destination == null) {
            return message;
        }
        Map<String, Object> sessionAttributes = accessor.getSessionAttributes();
        Object role = sessionAttributes == null
                ? null : sessionAttributes.get(StompHandshakeAuthInterceptor.USER_ROLE_ATTRIBUTE);
        Object rawUserId = sessionAttributes == null
                ? null : sessionAttributes.get(StompHandshakeAuthInterceptor.USER_ID_ATTRIBUTE);

        // 客服：自己的频道只能自己订，管理员频道只有管理员能订
        if (destination.startsWith(SUPPORT_USER_TOPIC_PREFIX)) {
            String owner = destination.substring(SUPPORT_USER_TOPIC_PREFIX.length());
            if (rawUserId != null && String.valueOf(rawUserId).equals(owner)) {
                return message;
            }
            log.warn("拒绝订阅他人客服频道 {}：当前用户 {}", destination, rawUserId);
            throw new MessagingException("无权订阅该主题：" + destination);
        }
        if (SUPPORT_ADMIN_TOPIC.equals(destination) || destination.startsWith(SUPPORT_ADMIN_TOPIC + "/")) {
            if (role instanceof String roleCode && ADMIN_ROLES.contains(roleCode)) {
                return message;
            }
            log.warn("拒绝订阅客服工作台主题 {}：当前角色 {} 不是管理员", destination, role);
            throw new MessagingException("无权订阅该主题：" + destination);
        }

        if (!destination.startsWith(ADMIN_TOPIC_PREFIX)) {
            return message;
        }
        if (role instanceof String roleCode && ADMIN_ROLES.contains(roleCode)) {
            return message;
        }
        log.warn("拒绝订阅后台主题 {}：当前角色 {} 不是管理员", destination, role);
        throw new MessagingException("无权订阅该主题：" + destination);
    }
}
