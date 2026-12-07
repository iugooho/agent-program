package com.travelagent.travelplanner.chat.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.chat.application.ChatLogs;
import com.travelagent.travelplanner.chat.application.ChatService;
import com.travelagent.travelplanner.chat.config.ChatProperties;
import com.travelagent.travelplanner.chat.domain.ChatMessage;
import com.travelagent.travelplanner.chat.domain.MessageRole;
import com.travelagent.travelplanner.chat.domain.MessageStatus;
import com.travelagent.travelplanner.chat.domain.MessageType;
import com.travelagent.travelplanner.chat.infrastructure.stream.InMemoryChatStreamHub;
import com.travelagent.travelplanner.chat.support.ChatTestSupport;
import com.travelagent.travelplanner.chat.support.LogCapture;
import com.travelagent.travelplanner.common.request.RequestContext;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 助手回复 SSE 的打开、回放与结束日志。 */
class ChatStreamControllerTest {

    private ChatService chatService;
    private InMemoryChatStreamHub streamHub;
    private ScheduledExecutorService scheduler;
    private ChatStreamController controller;
    private LogCapture capture;

    @BeforeEach
    void setUp() {
        chatService = mock(ChatService.class);
        ChatProperties properties = ChatTestSupport.properties();
        streamHub = new InMemoryChatStreamHub(properties);
        scheduler = Executors.newSingleThreadScheduledExecutor();
        controller = new ChatStreamController(
                chatService,
                streamHub,
                properties,
                new ObjectMapper().findAndRegisterModules(),
                scheduler);
        capture = LogCapture.attach(ChatLogs.LOGGER_NAME);
    }

    @AfterEach
    void tearDown() {
        scheduler.shutdownNow();
        MDC.clear();
        capture.close();
    }

    @Test
    @DisplayName("订阅已完成的回复：记 opened 与 snapshot_completed，不回放增量")
    void logsSnapshotForCompletedMessage() throws Exception {
        when(chatService.getOwnedMessage(1L, 5L, 42L))
                .thenReturn(message(42L, MessageStatus.COMPLETED));

        controller.stream(5L, 42L, null, null, authentication());

        assertThat(capture.await("event=chat.sse.closed", 3_000L)).isTrue();
        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("event=chat.sse.opened")
                .contains("stream=chat")
                .contains("messageId=42")
                .contains("resumed=false")
                .contains("status=COMPLETED"));
        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("event=chat.sse.closed")
                .contains("reason=snapshot_completed")
                .contains("sentChunks=0"));
    }

    @Test
    @DisplayName("断线重连带 Last-Event-ID：记 resumed、回放条数与正常完成")
    void logsReconnectAndReplay() throws Exception {
        AtomicReference<ChatMessage> state =
                new AtomicReference<>(message(42L, MessageStatus.STREAMING));
        when(chatService.getOwnedMessage(1L, 5L, 42L)).thenAnswer(invocation -> state.get());
        streamHub.begin(42L);
        streamHub.publish(42L, 1L, "a");
        streamHub.publish(42L, 2L, "b");
        MDC.put(RequestContext.REQUEST_ID_MDC_KEY, "req-abc");

        controller.stream(5L, 42L, "1", null, authentication());
        assertThat(capture.await("event=chat.sse.replayed", 3_000L)).isTrue();
        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("event=chat.sse.opened")
                .contains("resumed=true")
                .contains("afterSequence=1"));
        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("event=chat.sse.replayed")
                .contains("replayedChunks=1"));

        state.set(message(42L, MessageStatus.COMPLETED));
        streamHub.complete(42L);

        assertThat(capture.await("event=chat.sse.closed", 3_000L)).isTrue();
        var close = capture.find("event=chat.sse.closed");
        assertThat(close.getFormattedMessage())
                .contains("reason=completed")
                .contains("sentChunks=1")
                .contains("lastSequence=2");
        assertThat(close.getMDCPropertyMap()).containsEntry("requestId", "req-abc");
    }

    @Test
    @DisplayName("消息仍是 STREAMING 但总线里没有通道：记 stale 并补 error 帧")
    void logsStaleGeneration() throws Exception {
        when(chatService.getOwnedMessage(1L, 5L, 42L))
                .thenReturn(message(42L, MessageStatus.STREAMING));

        controller.stream(5L, 42L, null, null, authentication());

        assertThat(capture.await("event=chat.sse.closed", 3_000L)).isTrue();
        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("reason=stale"));
    }

    @Test
    @DisplayName("浏览器已经关掉连接：下一次写增量记 send_failed")
    void logsSendFailureAsDisconnect() throws Exception {
        when(chatService.getOwnedMessage(1L, 5L, 42L))
                .thenReturn(message(42L, MessageStatus.STREAMING));
        streamHub.begin(42L);

        SseEmitter emitter = controller.stream(5L, 42L, null, null, authentication());
        assertThat(capture.await("event=chat.sse.opened", 3_000L)).isTrue();
        Thread.sleep(100L);
        emitter.complete();
        streamHub.publish(42L, 1L, "x");

        assertThat(capture.await("event=chat.sse.closed", 3_000L)).isTrue();
        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("reason=send_failed"));
    }

    private ChatMessage message(long id, MessageStatus status) {
        LocalDateTime now = LocalDateTime.now();
        return new ChatMessage(
                id,
                5L,
                MessageRole.ASSISTANT,
                "",
                MessageType.STREAM,
                status,
                null,
                null,
                now,
                now);
    }

    private Authentication authentication() {
        AuthenticatedUser user = new AuthenticatedUser(
                1L, "tester", "USER", "session-1", List.of("USER"), List.of("chat.use"));
        return new UsernamePasswordAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("chat.use")));
    }
}
