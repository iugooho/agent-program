package com.travelagent.travelplanner.chat.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.travelagent.travelplanner.chat.domain.ChatMessage;
import com.travelagent.travelplanner.chat.domain.ChatMessageRepository;
import com.travelagent.travelplanner.chat.domain.Conversation;
import com.travelagent.travelplanner.chat.domain.ConversationRepository;
import com.travelagent.travelplanner.chat.domain.ConversationStatus;
import com.travelagent.travelplanner.chat.domain.MessageRole;
import com.travelagent.travelplanner.chat.domain.MessageStatus;
import com.travelagent.travelplanner.chat.domain.MessageType;
import com.travelagent.travelplanner.chat.domain.TripRequestRepository;
import com.travelagent.travelplanner.chat.support.ChatTestSupport;
import com.travelagent.travelplanner.chat.support.LogCapture;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;

/** 会话创建/删除与消息落库失败的结构化日志。 */
class ChatServiceLogTest {

    private ConversationRepository conversationRepository;
    private ChatMessageRepository messageRepository;
    private ChatService chatService;
    private LogCapture capture;

    @BeforeEach
    void setUp() {
        conversationRepository = mock(ConversationRepository.class);
        messageRepository = mock(ChatMessageRepository.class);
        TripRequestRepository tripRequestRepository = mock(TripRequestRepository.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        chatService = new ChatService(
                conversationRepository,
                messageRepository,
                tripRequestRepository,
                ChatTestSupport.properties(),
                eventPublisher);
        capture = LogCapture.attach(ChatLogs.LOGGER_NAME);
    }

    @AfterEach
    void tearDown() {
        capture.close();
    }

    @Test
    @DisplayName("创建会话记 event=chat.session.created，只记标题长度")
    void logsSessionCreated() {
        when(conversationRepository.create(1L, "新的旅行对话"))
                .thenReturn(conversation("新的旅行对话"));

        chatService.createConversation(1L, null);

        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("event=chat.session.created")
                .contains("userId=1")
                .contains("conversationId=5")
                .contains("titleLength=6")
                .doesNotContain("新的旅行对话"));
    }

    @Test
    @DisplayName("删除会话记 event=chat.session.deleted")
    void logsSessionDeleted() {
        when(conversationRepository.findByIdAndUser(5L, 1L))
                .thenReturn(Optional.of(conversation("待删除")));

        chatService.deleteConversation(1L, 5L);

        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("event=chat.session.deleted")
                .contains("userId=1")
                .contains("conversationId=5"));
    }

    @Test
    @DisplayName("用户消息落库失败先记日志再抛出，不吞异常")
    void logsUserMessagePersistFailure() {
        when(conversationRepository.findByIdAndUser(5L, 1L))
                .thenReturn(Optional.of(conversation("会话")));
        when(messageRepository.countByConversation(5L)).thenReturn(0L);
        when(messageRepository.create(
                eq(5L),
                eq(MessageRole.USER),
                eq(MessageType.TEXT),
                eq("去杭州"),
                eq(MessageStatus.COMPLETED),
                isNull(),
                isNull()))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        assertThatThrownBy(() -> chatService.sendMessage(1L, 5L, "去杭州"))
                .isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("event=chat.message.persist_failed")
                .contains("stage=insert_user_message")
                .contains("role=USER")
                .contains("conversationId=5")
                .contains("messageId=-"));
    }

    @Test
    @DisplayName("助手占位落库失败记 insert_reply_placeholder 阶段")
    void logsReplyPlaceholderPersistFailure() {
        when(conversationRepository.findByIdAndUser(5L, 1L))
                .thenReturn(Optional.of(conversation("会话")));
        when(messageRepository.countByConversation(5L)).thenReturn(0L);
        ChatMessage userMessage = message(11L, MessageRole.USER, "去杭州", MessageStatus.COMPLETED);
        when(messageRepository.create(
                eq(5L),
                eq(MessageRole.USER),
                eq(MessageType.TEXT),
                eq("去杭州"),
                eq(MessageStatus.COMPLETED),
                isNull(),
                isNull()))
                .thenReturn(userMessage);
        when(messageRepository.create(
                eq(5L),
                eq(MessageRole.ASSISTANT),
                eq(MessageType.STREAM),
                eq(""),
                eq(MessageStatus.PENDING),
                isNull(),
                isNull()))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        assertThatThrownBy(() -> chatService.sendMessage(1L, 5L, "去杭州"))
                .isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("stage=insert_reply_placeholder")
                .contains("role=ASSISTANT"));
    }

    private Conversation conversation(String title) {
        LocalDateTime now = LocalDateTime.now();
        return new Conversation(5L, 1L, title, ConversationStatus.ACTIVE, null, now, now);
    }

    private ChatMessage message(
            long id, MessageRole role, String content, MessageStatus status) {
        LocalDateTime now = LocalDateTime.now();
        return new ChatMessage(
                id,
                5L,
                role,
                content,
                role == MessageRole.ASSISTANT ? MessageType.STREAM : MessageType.TEXT,
                status,
                null,
                null,
                now,
                now);
    }
}
