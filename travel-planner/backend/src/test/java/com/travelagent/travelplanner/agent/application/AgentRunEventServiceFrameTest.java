package com.travelagent.travelplanner.agent.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.agent.infrastructure.AgentEventStreamClient;
import com.travelagent.travelplanner.agent.infrastructure.AgentEventStreamClient.SseSource;
import com.travelagent.travelplanner.runtime.application.RuntimeEventService;
import com.travelagent.travelplanner.stats.application.StatsEventRecorder;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.core.task.TaskExecutor;

/**
 * 事件帧到轨迹落库的分流：哪种帧该落哪张表，哪些帧根本不该落库。
 *
 * <p>{@link AgentTraceServiceTest} 管的是"给一份载荷，字段映射对不对"；这里管的是上一层——
 * 帧从流里读出来之后有没有被正确分派。两者缺一不可：映射写对了但分支写错，线上依然查不到工具轨迹。</p>
 */
class AgentRunEventServiceFrameTest {

    private final AgentEventStreamClient streamClient = mock(AgentEventStreamClient.class);

    private final AgentTraceService traceService = mock(AgentTraceService.class);

    private final PlanningSessionService sessionService = mock(PlanningSessionService.class);

    private final StatsEventRecorder statsEventRecorder = mock(StatsEventRecorder.class);

    private final RuntimeEventService runtimeEventService = mock(RuntimeEventService.class);

    private final AgentRunCompletionService completionService = mock(AgentRunCompletionService.class);

    /** 落库线程池用同步实现：测试里不需要真并发，同步才好断言。 */
    private final TaskExecutor persistExecutor = Runnable::run;

    private final AgentRunEventService service =
            new AgentRunEventService(
                    streamClient, traceService, new ObjectMapper(), sessionService, statsEventRecorder,
                    runtimeEventService, completionService, persistExecutor);

    /** 上游流读完（SseSource 被关闭）的信号，用来替代固定 sleep。 */
    private final CountDownLatch streamClosed = new CountDownLatch(1);

    @Test
    @DisplayName("agent.result 与 tool.result 各走各的落库入口")
    void dispatchesAgentAndToolFrames() throws Exception {
        mockStream("run-1",
                """
                {"type":"agent.result","agent":"qa","round":1,"status":"ok","ms":31,"seq":1}
                """,
                """
                {"type":"tool.result","agent":"plan_driving_route","round":2,"status":"degraded",
                 "reason":"高德超时，已降级","ms":37,"seq":2}
                """);

        service.track("trip-1", "run-1");

        assertThat(awaitStream()).isTrue();
        verify(traceService).recordAgentResult(eq("trip-1"), eq("run-1"),
                argThat((Map<String, Object> event) -> "qa".equals(event.get("agent"))));
        verify(traceService).recordToolResult(eq("trip-1"), eq("run-1"),
                argThat((Map<String, Object> event) -> "plan_driving_route".equals(event.get("agent"))));
        verify(statsEventRecorder).recordAgentStep("qa", 31, true);
        verify(statsEventRecorder).recordToolCalled(eq("plan_driving_route"), eq(true), eq(true), eq(37), any());
        verify(runtimeEventService).recordToolCall(eq("trip-1"), eq("run-1"), anyMap(), any());
    }

    @Test
    @DisplayName("没有 tripId 的 run 不落轨迹，只转发给前端")
    void skipsTracesWithoutTrip() throws Exception {
        mockStream("run-2",
                """
                {"type":"tool.result","agent":"geocode_place","round":1,"status":"ok","ms":5,"seq":1}
                """,
                """
                {"type":"agent.result","agent":"qa","round":1,"status":"ok","ms":9,"seq":2}
                """);

        service.track("", "run-2");

        assertThat(awaitStream()).isTrue();
        verifyNoInteractions(traceService);
    }

    @Test
    @DisplayName("心跳与 run.start 不产生轨迹行")
    void ignoresHeartbeatAndLifecycle() throws Exception {
        mockStream("run-3",
                """
                {"type":"heartbeat","seq":1}
                """,
                """
                {"type":"run.start","seq":2}
                """);

        service.track("trip-3", "run-3");

        assertThat(awaitStream()).isTrue();
        verify(traceService, after(200).never()).recordToolResult(any(), any(), anyMap());
        verify(traceService, after(200).never()).recordAgentResult(any(), any(), anyMap());
    }

    @Test
    @DisplayName("run.end=completed 记录一次生成行程")
    void recordsCompletedTripMetric() throws Exception {
        mockStream("run-4", """
                {"type":"itinerary","title":"西安 2 日","days":2,"destination":"西安","seq":1}
                """, """
                {"type":"run.end","status":"completed","seq":2}
                """);

        service.track("trip-4", "run-4");

        assertThat(awaitStream()).isTrue();
        verify(statsEventRecorder).recordTripGenerated(eq("西安"), anyInt(), isNull());
    }

    @Test
    @DisplayName("run.end=completed 触发成稿落库，追问不触发")
    void persistsItineraryOnlyOnCompleted() throws Exception {
        mockStream("run-7", """
                {"type":"itinerary","title":"厦门 3 日","days":3,"destination":"厦门","seq":1}
                """, """
                {"type":"run.end","status":"completed","seq":2}
                """);
        service.track("trip-7", "run-7");
        assertThat(awaitStream()).isTrue();
        verify(completionService).complete(argThat(completion ->
                "run-7".equals(completion.runId()) && "trip-7".equals(completion.tripId())));
    }

    @Test
    @DisplayName("clarify 收尾不落库，没有成稿可写")
    void skipsPersistOnClarify() throws Exception {
        mockStream("run-8", """
                {"type":"run.end","status":"clarify","seq":1}
                """);
        service.track("trip-8", "run-8");
        assertThat(awaitStream()).isTrue();
        verify(completionService, after(200).never()).complete(any());
    }

    @Test
    @DisplayName("tool.result 记录工具成功、降级与实际耗时")
    void recordsToolMetric() throws Exception {
        mockStream("run-5", """
                {"type":"tool.result","agent":"research.collect","status":"degraded",
                 "ms":420,"reason":"高德超时","seq":1}
                """);

        service.track("trip-5", "run-5");

        assertThat(awaitStream()).isTrue();
        verify(statsEventRecorder).recordToolCalled(eq("research.collect"), eq(true), eq(true), eq(420), any());
    }

    @Test
    @DisplayName("agent.result=degraded 单独记录降级，不进入工具成功率")
    void recordsAgentDegraded() throws Exception {
        mockStream("run-6", """
                {"type":"agent.result","agent":"critic","status":"degraded",
                 "ms":35,"reason":"质检超时","seq":1}
                """);

        service.track("trip-6", "run-6");

        assertThat(awaitStream()).isTrue();
        verify(statsEventRecorder).recordDegraded(eq("critic"), eq(35), any());
        verify(runtimeEventService).recordAgentStep(eq("trip-6"), eq("run-6"), anyMap(), any());
    }

    /**
     * 让 {@code open(runId)} 返回一段固定的帧序列，读完即结束。
     *
     * @param runId run 标识
     * @param frames 依次吐出的帧载荷
     * @throws Exception mock 声明异常
     */
    private void mockStream(String runId, String... frames) throws Exception {
        SseSource source = mock(SseSource.class);
        when(source.nextData()).thenAnswer(new FrameSequence(frames));
        doAnswer(invocation -> {
            streamClosed.countDown();
            return null;
        }).when(source).close();
        when(streamClient.open(runId)).thenReturn(source);
    }

    /**
     * 等上游流读完。
     *
     * @return 是否在 3 秒内读完
     * @throws InterruptedException 等待被中断
     */
    private boolean awaitStream() throws InterruptedException {
        return streamClosed.await(3, TimeUnit.SECONDS);
    }

    /**
     * 按顺序吐帧，取完返回 {@code null}（表示流结束）。
     */
    private static final class FrameSequence implements org.mockito.stubbing.Answer<String> {

        private final String[] frames;

        private int cursor;

        /**
         * 构造序列。
         *
         * @param frames 帧载荷
         */
        private FrameSequence(String[] frames) {
            this.frames = frames;
        }

        @Override
        public String answer(InvocationOnMock invocation) {
            return cursor < frames.length ? frames[cursor++] : null;
        }
    }
}
