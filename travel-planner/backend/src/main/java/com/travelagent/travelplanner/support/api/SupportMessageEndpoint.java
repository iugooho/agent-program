package com.travelagent.travelplanner.support.api;

import java.util.Map;
import java.util.Set;

import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.config.StompHandshakeAuthInterceptor;
import com.travelagent.travelplanner.support.application.SupportChatService;
import com.travelagent.travelplanner.support.application.SupportRealtimePublisher;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.stereotype.Controller;

/**
 * STOMP 发消息入口：{@code /app/support.send}。
 *
 * <p>为什么不用 REST：聊天要的是「一条连接上双向走」，HTTP 每发一条都要重新握手 TLS，
 * 而且服务端回消息还得另开推送通道。既然项目已经有 STOMP 和 JWT 握手，
 * 发送也走这条连接最省事。</p>
 *
 * <p>发送人取自握手时写入 session 的 {@code wsUserId} / {@code wsUserRole}，
 * 不用 {@link AuthenticatedUserProvider}：STOMP 线程上没有 SecurityContext，
 * 那一套在这里取不到人。</p>
 */
@Controller
public class SupportMessageEndpoint {

    private static final Logger log = LoggerFactory.getLogger(SupportMessageEndpoint.class);

    /** 允许当作管理员发送的角色。 */
    private static final Set<String> ADMIN_ROLES = Set.of("ADMIN", "SUPER_ADMIN");

    private final SupportChatService supportChatService;
    private final SupportRealtimePublisher publisher;

    /**
     * 构造入口。
     *
     * @param supportChatService 客服会话服务
     * @param publisher 实时推送，用来把失败原因回给发送人
     */
    public SupportMessageEndpoint(
            SupportChatService supportChatService,
            SupportRealtimePublisher publisher) {
        this.supportChatService = supportChatService;
        this.publisher = publisher;
    }

    /**
     * 收一条消息并落库，落库后由服务层推送。
     *
     * @param payload 消息内容
     * @param headers STOMP 帧头，用来取握手时写入的会话属性
     */
    @MessageMapping("/support.send")
    public void send(SupportSendPayload payload, SimpMessageHeaderAccessor headers) {
        Map<String, Object> attributes = headers.getSessionAttributes();
        Object rawUserId = attributes == null
                ? null : attributes.get(StompHandshakeAuthInterceptor.USER_ID_ATTRIBUTE);
        if (!(rawUserId instanceof Long userId)) {
            // 理论上到不了这里：握手鉴权已经挡过没登录的连接
            throw new MessagingException("连接未认证，请重新登录后再发送");
        }
        Object role = attributes.get(StompHandshakeAuthInterceptor.USER_ROLE_ATTRIBUTE);
        boolean admin = role instanceof String code && ADMIN_ROLES.contains(code);
        if (payload == null) {
            throw new MessagingException("消息内容为空");
        }
        try {
            if (admin) {
                if (payload.conversationId() == null) {
                    throw new BusinessException(ErrorCode.PARAM_INVALID, "管理员回复必须指定会话");
                }
                supportChatService.sendFromAdmin(
                        userId, payload.conversationId(), payload.content(),
                        payload.contentType(), payload.clientMsgId());
            } else {
                supportChatService.sendFromUser(
                        userId, payload.conversationId(), payload.content(),
                        payload.contentType(), payload.clientMsgId());
            }
        } catch (RuntimeException exception) {
            // 失败原因要回到发送人界面上：这里不再往外抛，抛出去浏览器收不到任何反馈
            log.warn("客服消息发送失败: userId={}, conversationId={}, cause={}",
                    userId, payload.conversationId(), exception.getMessage());
            publisher.pushError(userId, errorMessage(exception));
        }
    }

    /** 业务异常直接用它的文案，其他异常给个不出卖内部细节的兜底。 */
    private static String errorMessage(RuntimeException exception) {
        if (exception instanceof BusinessException business) {
            return business.getMessage();
        }
        if (exception instanceof MessagingException messaging) {
            return messaging.getMessage();
        }
        return "消息发送失败，请稍后再试";
    }
}
