package com.travelagent.travelplanner.agent.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.function.Consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.agent.infrastructure.AgentGatewayClient;
import com.travelagent.travelplanner.agent.infrastructure.persistence.PlanningSessionMapper;
import com.travelagent.travelplanner.agent.infrastructure.persistence.PlanningTripOwner;
import com.travelagent.travelplanner.chat.infrastructure.persistence.TripRequestMapper;
import com.travelagent.travelplanner.itinerary.application.engine.ItineraryRepository;
import com.travelagent.travelplanner.itinerary.domain.plan.IntensityLevel;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.SavedItinerary;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 成稿落库：什么时候写、写成什么样、什么时候坚决不写。
 *
 * <p>这一段最容易出两类错：把同一 run 写两版（重复版本），或者把空成稿写进去（
 * 历史里出现一条点不开的行程）。两类都不报错，只在上线后慢慢变脏，所以必须用测试钉住。</p>
 */
class AgentRunItineraryHandlerTest {

    private static final String SNAKE_CASE_ITINERARY = """
            {
              "title": "厦门 3 天 2 晚·海边慢游",
              "destination": "厦门",
              "days_count": 3,
              "people": 2,
              "estimated_total": 7390,
              "narrative": "避开人潮，走沙滩和老街。",
              "days": [
                {
                  "day": 1, "date": "2026-10-01", "label": "到厦门", "city": "厦门",
                  "segments": [
                    {"type": "transport", "name": "高铁 上海虹桥→厦门北", "start": "08:00",
                     "end": "13:30", "cost": 780, "address": "厦门北站"},
                    {"type": "attraction", "name": "曾厝垵", "start": "15:00", "end": "18:00",
                     "cost": 0, "note": "人多，建议傍晚去"}
                  ]
                },
                {
                  "day": 2, "date": "2026-10-02", "label": "鼓浪屿", "city": "厦门",
                  "segments": [
                    {"type": "attraction", "name": "日光岩", "start": "09:00", "end": "11:30", "cost": 50}
                  ]
                }
              ]
            }
            """;

    private final AgentGatewayClient gatewayClient = mock(AgentGatewayClient.class);

    private final PlanningSessionMapper planningSessionMapper = mock(PlanningSessionMapper.class);

    private final TripRequestMapper tripRequestMapper = mock(TripRequestMapper.class);

    private final ItineraryRepository itineraryRepository = mock(ItineraryRepository.class);

    private final TransactionTemplate transactionTemplate = mock(TransactionTemplate.class);

    private final ObjectMapper objectMapper = new ObjectMapper();

    private AgentRunItineraryHandler handler;

    @BeforeEach
    void setUp() {
        // 事务模板在测试里直接执行回调：真实的事务边界由 Spring 保证，这里只验证业务编排
        doAnswer(invocation -> {
            Consumer<TransactionStatus> action = invocation.getArgument(0);
            action.accept(null);
            return null;
        }).when(transactionTemplate).executeWithoutResult(org.mockito.ArgumentMatchers.<Consumer<TransactionStatus>>any());
        handler = new AgentRunItineraryHandler(gatewayClient, new AgentItineraryMapper(),
                planningSessionMapper, tripRequestMapper, itineraryRepository, transactionTemplate);
    }

    @Test
    @DisplayName("成稿落库：写明细、存原文、记 run 绑定")
    void persistsCompletedItinerary() throws Exception {
        when(planningSessionMapper.findItineraryIdByRun("run-1")).thenReturn(null);
        when(planningSessionMapper.findTripOwner("trip-1")).thenReturn(new PlanningTripOwner(11L, 5L, "去厦门"));
        when(planningSessionMapper.findDepartmentId(5L)).thenReturn(3L);
        when(tripRequestMapper.findIdByConversation(11L)).thenReturn(7L);
        when(itineraryRepository.findCurrentByRequest(7L)).thenReturn(Optional.empty());
        when(itineraryRepository.insert(any())).thenAnswer(invocation -> withId(invocation.getArgument(0), 99L));

        handler.handle(completion("run-1", "trip-1", objectMapper.readTree(SNAKE_CASE_ITINERARY)));

        ArgumentCaptor<SavedItinerary> captor = ArgumentCaptor.forClass(SavedItinerary.class);
        verify(itineraryRepository).insert(captor.capture());
        SavedItinerary saved = captor.getValue();
        assertThat(saved.tripRequestId()).isEqualTo(7L);
        assertThat(saved.ownerId()).isEqualTo(5L);
        assertThat(saved.departmentId()).isEqualTo(3L);
        assertThat(saved.version()).isEqualTo(1);
        assertThat(saved.current()).isTrue();
        assertThat(saved.title()).isEqualTo("厦门 3 天 2 晚·海边慢游");
        assertThat(saved.itinerary().totalDays()).isEqualTo(3);
        assertThat(saved.itinerary().travelers()).isEqualTo(2);
        assertThat(saved.itinerary().destinations()).containsExactly("厦门");
        assertThat(saved.itinerary().days()).hasSize(2);
        assertThat(saved.itinerary().days().get(0).items()).hasSize(2);
        assertThat(saved.itinerary().days().get(0).items().get(0).type()).isEqualTo(ItineraryItemType.TRANSPORT);
        assertThat(saved.itinerary().days().get(0).items().get(1).type()).isEqualTo(ItineraryItemType.ATTRACTION);
        assertThat(saved.itinerary().days().get(0).items().get(1).startTime()).isEqualTo("15:00");
        assertThat(saved.itinerary().days().get(0).intensity()).isEqualTo(IntensityLevel.BALANCED);
        assertThat(saved.itinerary().budget().total()).isEqualByComparingTo("7390");

        verify(planningSessionMapper).insertAgentPayload(eq(99L), eq("run-1"), anyString());
        verify(planningSessionMapper).bindRun(eq("run-1"), eq(99L), eq(7L));
    }

    @Test
    @DisplayName("同一 run 重复回调只落一版")
    void skipsAlreadyPersistedRun() throws Exception {
        when(planningSessionMapper.findItineraryIdByRun("run-2")).thenReturn(88L);

        handler.handle(completion("run-2", "trip-2", objectMapper.readTree(SNAKE_CASE_ITINERARY)));

        verifyNoInteractions(itineraryRepository);
        verify(gatewayClient, never()).getItinerary(anyString());
    }

    @Test
    @DisplayName("非 completed 不落库")
    void skipsNonCompletedStatus() {
        handler.handle(new AgentRunCompletion("run-3", "trip-3", "clarify", null, null, null));

        verifyNoInteractions(planningSessionMapper, itineraryRepository);
    }

    @Test
    @DisplayName("回调没带 JSON 时向 agent 补拉，拉不到就放弃")
    void skipsWhenPayloadUnavailable() {
        when(planningSessionMapper.findItineraryIdByRun("run-4")).thenReturn(null);
        when(gatewayClient.getItinerary("run-4"))
                .thenReturn(new AgentGatewayClient.ItineraryPayload("run-4", "no_itinerary", null, "", null));

        handler.handle(new AgentRunCompletion("run-4", "trip-4", "completed", null, null, null));

        verifyNoInteractions(itineraryRepository);
    }

    @Test
    @DisplayName("重新生成时接上一版版本号，旧版本先关当前")
    void incrementsVersionAndClosesPrevious() throws Exception {
        when(planningSessionMapper.findItineraryIdByRun("run-5")).thenReturn(null);
        when(planningSessionMapper.findTripOwner("trip-5")).thenReturn(new PlanningTripOwner(12L, 5L, "去厦门"));
        when(tripRequestMapper.findIdByConversation(12L)).thenReturn(8L);
        SavedItinerary previous = new SavedItinerary(50L, 8L, 5L, 3L, 2, null, true, null, "旧版",
                TripItinerary.empty("旧版", "2026-09-01", 2, 2), null, null, null);
        when(itineraryRepository.findCurrentByRequest(8L)).thenReturn(Optional.of(previous));
        when(itineraryRepository.closeCurrent(50L, 2)).thenReturn(true);
        when(itineraryRepository.insert(any())).thenAnswer(invocation -> withId(invocation.getArgument(0), 51L));

        handler.handle(completion("run-5", "trip-5", objectMapper.readTree(SNAKE_CASE_ITINERARY)));

        verify(itineraryRepository).closeCurrent(50L, 2);
        ArgumentCaptor<SavedItinerary> captor = ArgumentCaptor.forClass(SavedItinerary.class);
        verify(itineraryRepository).insert(captor.capture());
        assertThat(captor.getValue().version()).isEqualTo(3);
    }

    @Test
    @DisplayName("旧版本关不掉就不写，避免出现两个当前版本")
    void abortsWhenPreviousCannotBeClosed() throws Exception {
        when(planningSessionMapper.findItineraryIdByRun("run-6")).thenReturn(null);
        when(planningSessionMapper.findTripOwner("trip-6")).thenReturn(new PlanningTripOwner(13L, 5L, "去厦门"));
        when(tripRequestMapper.findIdByConversation(13L)).thenReturn(9L);
        SavedItinerary previous = new SavedItinerary(60L, 9L, 5L, 3L, 1, null, true, null, "旧版",
                TripItinerary.empty("旧版", "2026-09-01", 2, 2), null, null, null);
        when(itineraryRepository.findCurrentByRequest(9L)).thenReturn(Optional.of(previous));
        when(itineraryRepository.closeCurrent(60L, 1)).thenReturn(false);

        handler.handle(completion("run-6", "trip-6", objectMapper.readTree(SNAKE_CASE_ITINERARY)));

        verify(itineraryRepository, never()).insert(any());
        verify(planningSessionMapper, never()).insertAgentPayload(anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("找不到会话归属时按 run 兜底")
    void resolvesOwnerByRunWhenTripIdMissing() throws Exception {
        when(planningSessionMapper.findItineraryIdByRun("run-7")).thenReturn(null);
        when(planningSessionMapper.findTripOwnerByRun("run-7")).thenReturn(new PlanningTripOwner(14L, 6L, "去厦门"));
        when(tripRequestMapper.findIdByConversation(14L)).thenReturn(10L);
        when(itineraryRepository.findCurrentByRequest(10L)).thenReturn(Optional.empty());
        when(itineraryRepository.insert(any())).thenAnswer(invocation -> withId(invocation.getArgument(0), 70L));

        handler.handle(completion("run-7", "", objectMapper.readTree(SNAKE_CASE_ITINERARY)));

        verify(planningSessionMapper).findTripOwnerByRun("run-7");
        verify(planningSessionMapper).bindRun(eq("run-7"), eq(70L), eq(10L));
    }

    @Test
    @DisplayName("成稿没给标题时用会话标题兜底，不因 NOT NULL 整条失败")
    void fallsBackToConversationTitle() throws Exception {
        when(planningSessionMapper.findItineraryIdByRun("run-9")).thenReturn(null);
        when(planningSessionMapper.findTripOwner("trip-9"))
                .thenReturn(new PlanningTripOwner(15L, 5L, "国庆从上海出发去厦门"));
        when(tripRequestMapper.findIdByConversation(15L)).thenReturn(11L);
        when(itineraryRepository.findCurrentByRequest(11L)).thenReturn(Optional.empty());
        when(itineraryRepository.insert(any())).thenAnswer(invocation -> withId(invocation.getArgument(0), 90L));

        String noTitle = """
                {"destination":"厦门","days_count":1,"people":2,"estimated_total":100,
                 "days":[{"day":1,"date":"2026-10-01","city":"厦门","segments":[]}]}
                """;
        handler.handle(completion("run-9", "trip-9", objectMapper.readTree(noTitle)));

        ArgumentCaptor<SavedItinerary> captor = ArgumentCaptor.forClass(SavedItinerary.class);
        verify(itineraryRepository).insert(captor.capture());
        assertThat(captor.getValue().title()).isEqualTo("国庆从上海出发去厦门");
    }

    /**
     * 组装一次完稿回调。
     *
     * @param runId run 标识
     * @param tripId 行程标识
     * @param itinerary 成稿 JSON
     * @return 回调载荷
     */
    private AgentRunCompletion completion(String runId, String tripId, JsonNode itinerary) {
        return new AgentRunCompletion(runId, tripId, "completed", itinerary, null, null);
    }

    /**
     * 给快照补一个主键，模拟插入回填。
     *
     * @param source 原快照
     * @param id 主键
     * @return 带主键的快照
     */
    private SavedItinerary withId(SavedItinerary source, long id) {
        return new SavedItinerary(id, source.tripRequestId(), source.ownerId(), source.departmentId(),
                source.version(), source.status(), source.current(), source.totalCost(), source.title(),
                source.itinerary(), source.shareToken(), source.createTime(), source.updateTime());
    }
}
