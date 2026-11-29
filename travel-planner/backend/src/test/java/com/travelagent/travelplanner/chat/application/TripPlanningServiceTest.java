package com.travelagent.travelplanner.chat.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.chat.api.ConversationResponse;
import com.travelagent.travelplanner.chat.domain.ConversationRepository;
import com.travelagent.travelplanner.chat.domain.PlanningProgress;
import com.travelagent.travelplanner.chat.domain.PlanningStage;
import com.travelagent.travelplanner.chat.domain.PlanningStatus;
import com.travelagent.travelplanner.chat.domain.TripRequest;
import com.travelagent.travelplanner.chat.domain.TripRequestRepository;
import com.travelagent.travelplanner.chat.support.ChatTestSupport;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

/** 规划入口用例：建会话与占位、发布解析事件、归属校验。 */
class TripPlanningServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 10, 0);

    private ConversationRepository conversationRepository;
    private TripRequestRepository tripRequestRepository;
    private ChatService chatService;
    private PlanningProgressSource progressSource;
    private ApplicationEventPublisher eventPublisher;
    private TripPlanningService service;

    @BeforeEach
    void setUp() {
        conversationRepository = mock(ConversationRepository.class);
        tripRequestRepository = mock(TripRequestRepository.class);
        chatService = mock(ChatService.class);
        progressSource = mock(PlanningProgressSource.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        service = new TripPlanningService(
                conversationRepository,
                tripRequestRepository,
                chatService,
                progressSource,
                ChatTestSupport.properties(),
                eventPublisher,
                new ObjectMapper());
    }

    @Test
    @DisplayName("发起规划会建会话、落请求占位并发布解析事件")
    void startTripCreatesConversationAndPublishesEvent() {
        when(chatService.createConversation(eq(1L), anyString())).thenReturn(
                new ConversationResponse(11L, "从成都去云南 5 天", "ACTIVE", null, 0, "", null, NOW, NOW));
        when(tripRequestRepository.create(eq(11L), contains("从成都去云南 5 天"))).thenReturn(
                new TripRequest(21L, 11L, "{\"message\":\"从成都去云南 5 天\"}", null, NOW));
        when(progressSource.progress(21L)).thenReturn(Optional.of(PlanningProgress.of(
                21L, PlanningStage.REQUEST_PARSING, PlanningStatus.RUNNING, "等待解析", NOW)));

        var created = service.startTrip(1L, "  从成都去云南 5 天  ");

        assertThat(created.tripId()).isEqualTo(21L);
        assertThat(created.conversationId()).isEqualTo(11L);
        assertThat(created.progress().stage()).isEqualTo("REQUEST_PARSING");
        ArgumentCaptor<TripRequestCreated> captor = ArgumentCaptor.forClass(TripRequestCreated.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().message()).isEqualTo("从成都去云南 5 天");
        assertThat(captor.getValue().userId()).isEqualTo(1L);
    }

    @Test
    @DisplayName("空需求直接拒绝，不建会话")
    void blankMessageIsRejected() {
        assertThatThrownBy(() -> service.startTrip(1L, "   "))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.PARAM_INVALID);
        verify(chatService, never()).createConversation(anyLong(), any());
    }

    @Test
    @DisplayName("别人的规划请求一律按不存在处理，不泄露存在性")
    void foreignTripIsReportedAsNotFound() {
        when(tripRequestRepository.findById(21L)).thenReturn(Optional.of(
                new TripRequest(21L, 11L, "{}", null, NOW)));
        when(conversationRepository.findByIdAndUser(11L, 2L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.sendMessage(2L, 21L, "改一下"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.TRIP_REQUEST_NOT_FOUND);
        verify(chatService, never()).sendMessage(anyLong(), anyLong(), anyString());
    }
}
