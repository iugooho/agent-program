package com.travelagent.travelplanner.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

/**
 * 订阅级授权测试：后台统计主题只有管理员能订阅，普通用户和游客一律拒绝。
 */
class StompSubscriptionAuthInterceptorTest {

    private static final String STATS_TOPIC = "/topic/stats/realtime";

    private static final String TRIP_TOPIC = "/topic/trips/1001";

    @Test
    void rejectsNormalUserOnStatsTopic() {
        StompSubscriptionAuthInterceptor interceptor = new StompSubscriptionAuthInterceptor(true);
        Message<?> message = subscribe(STATS_TOPIC, "USER");

        assertThatThrownBy(() -> interceptor.preSend(message, null))
                .isInstanceOf(MessagingException.class)
                .hasMessageContaining(STATS_TOPIC);
    }

    @Test
    void rejectsSubscriptionWithoutRole() {
        StompSubscriptionAuthInterceptor interceptor = new StompSubscriptionAuthInterceptor(true);

        assertThatThrownBy(() -> interceptor.preSend(subscribe(STATS_TOPIC, null), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    void allowsAdminOnStatsTopic() {
        StompSubscriptionAuthInterceptor interceptor = new StompSubscriptionAuthInterceptor(true);

        assertThat(interceptor.preSend(subscribe(STATS_TOPIC, "ADMIN"), null)).isNotNull();
        assertThat(interceptor.preSend(subscribe(STATS_TOPIC, "SUPER_ADMIN"), null)).isNotNull();
    }

    @Test
    void allowsNormalUserOnTripTopic() {
        StompSubscriptionAuthInterceptor interceptor = new StompSubscriptionAuthInterceptor(true);

        assertThat(interceptor.preSend(subscribe(TRIP_TOPIC, "USER"), null)).isNotNull();
    }

    @Test
    void allowsSubscriptionWhenAuthDisabled() {
        StompSubscriptionAuthInterceptor interceptor = new StompSubscriptionAuthInterceptor(false);

        assertThat(interceptor.preSend(subscribe(STATS_TOPIC, "USER"), null)).isNotNull();
    }

    @Test
    void rejectsClientSendToBrokerTopic() {
        StompSubscriptionAuthInterceptor interceptor = new StompSubscriptionAuthInterceptor(true);

        assertThatThrownBy(() -> interceptor.preSend(send("/topic/stats/realtime", "ADMIN"), null))
                .isInstanceOf(MessagingException.class)
                .hasMessageContaining("/topic/stats/realtime");
        assertThatThrownBy(() -> interceptor.preSend(send("/topic/support/admin", "USER"), null))
                .isInstanceOf(MessagingException.class);
        assertThatThrownBy(() -> interceptor.preSend(send("/topic/support/user/7", "USER"), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    void rejectsClientSendToBrokerTopicEvenWhenAuthDisabled() {
        StompSubscriptionAuthInterceptor interceptor = new StompSubscriptionAuthInterceptor(false);

        assertThatThrownBy(() -> interceptor.preSend(send("/topic/stats/realtime", "USER"), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    void allowsClientSendToApplicationDestination() {
        StompSubscriptionAuthInterceptor interceptor = new StompSubscriptionAuthInterceptor(true);

        assertThat(interceptor.preSend(send("/app/support.send", "USER"), null)).isNotNull();
    }

    private static Message<?> send(String destination, String role) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination(destination);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static Message<?> subscribe(String destination, String role) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(destination);
        Map<String, Object> sessionAttributes = new HashMap<>();
        if (role != null) {
            sessionAttributes.put(StompHandshakeAuthInterceptor.USER_ROLE_ATTRIBUTE, role);
        }
        accessor.setSessionAttributes(sessionAttributes);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
