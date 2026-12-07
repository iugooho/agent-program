package com.travelagent.travelplanner.chat.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelagent.travelplanner.chat.config.ChatProperties;
import com.travelagent.travelplanner.chat.domain.ChatMessageRepository;
import com.travelagent.travelplanner.chat.domain.ChatModelPort;
import com.travelagent.travelplanner.chat.domain.ChatModelPort.ChatPrompt;
import com.travelagent.travelplanner.chat.domain.ConversationRepository;
import com.travelagent.travelplanner.chat.support.ChatTestSupport;
import com.travelagent.travelplanner.chat.support.LogCapture;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/** 异步生成过程中的消息落库失败日志，以及 requestId 的传递。 */
class ChatReplyWorkerLogTest {

    private ChatMessageRepository messageRepository;
    private ConversationRepository conversationRepository;
    private ChatPromptAssembler promptAssembler;
    private ChatModelRouter modelRouter;
    private ChatStreamHub streamHub;
    private LogCapture capture;

    @BeforeEach
    void setUp() {
        messageRepository = mock(ChatMessageRepository.class);
        conversationRepository = mock(ConversationRepository.class);
        promptAssembler = mock(ChatPromptAssembler.class);
        modelRouter = mock(ChatModelRouter.class);
        streamHub = mock(ChatStreamHub.class);
        capture = LogCapture.attach(ChatLogs.LOGGER_NAME);
    }

    @AfterEach
    void tearDown() {
        capture.close();
    }

    @Test
    @DisplayName("标记 STREAMING 失败时记 mark_streaming，并让订阅者收到失败")
    void logsMarkStreamingFailure() {
        when(messageRepository.markStreaming(12L, ""))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        worker(ChatTestSupport.properties())
                .onReplyRequested(new ChatReplyRequested(5L, 12L, 1L, "req-1"));

        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("event=chat.message.persist_failed")
                .contains("stage=mark_streaming")
                .contains("conversationId=5")
                .contains("messageId=12"));
        verify(streamHub).fail(eq(12L), eq(ErrorCode.CHAT_GENERATION_FAILED.code()), anyString());
    }

    @Test
    @DisplayName("最终落库失败记 complete_reply，并带上发起请求的 requestId")
    void logsCompleteFailureWithRequestId() {
        when(messageRepository.markStreaming(12L, "")).thenReturn(1);
        when(promptAssembler.assemble(5L, 12L)).thenReturn(new ChatPrompt("sys", List.of()));
        ChatModelPort model = mock(ChatModelPort.class);
        when(model.id()).thenReturn("test-model");
        when(model.stream(any())).thenReturn(Stream.of("你好"));
        when(modelRouter.resolve()).thenReturn(model);
        when(modelRouter.find(anyString())).thenReturn(Optional.empty());
        doThrow(new DataAccessResourceFailureException("db down"))
                .when(messageRepository)
                .complete(12L, "你好", "test-model");

        worker(ChatTestSupport.properties())
                .onReplyRequested(new ChatReplyRequested(5L, 12L, 1L, "req-1"));

        var event = capture.find("stage=complete_reply");
        assertThat(event).isNotNull();
        assertThat(event.getFormattedMessage())
                .contains("messageId=12")
                .contains("userId=1");
        assertThat(event.getMDCPropertyMap()).containsEntry("requestId", "req-1");
        verify(streamHub).fail(eq(12L), eq(ErrorCode.CHAT_GENERATION_FAILED.code()), anyString());
        verify(messageRepository).fail(12L, "你好", "回复生成失败，请稍后重新发送");
    }

    @Test
    @DisplayName("流式过程中刷写部分内容失败记 flush_content")
    void logsFlushFailure() {
        when(messageRepository.markStreaming(12L, "")).thenReturn(1);
        when(promptAssembler.assemble(5L, 12L)).thenReturn(new ChatPrompt("sys", List.of()));
        ChatModelPort model = mock(ChatModelPort.class);
        when(model.id()).thenReturn("test-model");
        when(model.stream(any())).thenReturn(Stream.of("a", "b").map(content -> {
            if ("b".equals(content)) {
                sleep(300L);
            }
            return content;
        }));
        when(modelRouter.resolve()).thenReturn(model);
        when(modelRouter.find(anyString())).thenReturn(Optional.empty());
        doThrow(new DataAccessResourceFailureException("db down"))
                .when(messageRepository)
                .updateContent(anyLong(), anyString());

        worker(withFlushInterval(ChatTestSupport.properties(), 200L))
                .onReplyRequested(new ChatReplyRequested(5L, 12L, 1L, null));

        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("stage=flush_content")
                .contains("messageId=12"));
    }

    private ChatReplyWorker worker(ChatProperties properties) {
        return new ChatReplyWorker(
                messageRepository,
                conversationRepository,
                promptAssembler,
                modelRouter,
                streamHub,
                properties,
                Runnable::run);
    }

    private ChatProperties withFlushInterval(ChatProperties base, long flushIntervalMs) {
        return new ChatProperties(
                base.providers(),
                base.defaultTitle(),
                base.systemPrompt(),
                base.contextMessages(),
                base.contextCharBudget(),
                base.titleMaxLength(),
                base.previewMaxLength(),
                base.maxContentChars(),
                base.streamTimeout(),
                base.heartbeatInterval(),
                base.progressPollInterval(),
                base.replayRetention(),
                flushIntervalMs,
                base.maxBufferedChunks(),
                base.fallbackEnabled(),
                base.ruleChunkDelay(),
                base.executor());
    }

    private void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
