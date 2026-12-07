package com.travelagent.travelplanner.chat.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.chat.application.ChatLogs;
import com.travelagent.travelplanner.chat.application.PlanningProgressSource;
import com.travelagent.travelplanner.chat.application.TripPlanningService;
import com.travelagent.travelplanner.chat.config.ChatProperties;
import com.travelagent.travelplanner.chat.domain.PlanningProgress;
import com.travelagent.travelplanner.chat.domain.PlanningStage;
import com.travelagent.travelplanner.chat.domain.PlanningStatus;
import com.travelagent.travelplanner.chat.support.ChatTestSupport;
import com.travelagent.travelplanner.chat.support.LogCapture;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** 规划进度 SSE 的打开与结束日志。 */
class TripStreamControllerTest {

    private TripPlanningService tripPlanningService;
    private PlanningProgressSource progressSource;
    private ScheduledExecutorService scheduler;
    private TripStreamController controller;
    private LogCapture capture;

    @BeforeEach
    void setUp() {
        tripPlanningService = mock(TripPlanningService.class);
        progressSource = mock(PlanningProgressSource.class);
        ChatProperties properties = ChatTestSupport.properties();
        scheduler = Executors.newSingleThreadScheduledExecutor();
        controller = new TripStreamController(
                tripPlanningService,
                progressSource,
                properties,
                new ObjectMapper().findAndRegisterModules(),
                scheduler);
        capture = LogCapture.attach(ChatLogs.LOGGER_NAME);
    }

    @AfterEach
    void tearDown() {
        scheduler.shutdownNow();
        capture.close();
    }

    @Test
    @DisplayName("进度已是终态：记 opened（带阶段）与 completed")
    void logsCompletedStream() throws Exception {
        when(tripPlanningService.progress(1L, 7L)).thenReturn(response("COMPLETED", "COMPLETED"));
        when(progressSource.progress(7L)).thenReturn(Optional.of(progress()));

        controller.stream(7L, authentication());

        assertThat(capture.await("event=chat.sse.closed", 3_000L)).isTrue();
        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("event=chat.sse.opened")
                .contains("stream=progress")
                .contains("tripId=7")
                .contains("stage=COMPLETED")
                .contains("status=COMPLETED"));
        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("event=chat.sse.closed")
                .contains("stream=progress")
                .contains("reason=completed")
                .contains("sentEvents=3"));
    }

    @Test
    @DisplayName("进度快照读不到：补 error 帧并记 snapshot_failed")
    void logsSnapshotFailure() throws Exception {
        when(tripPlanningService.progress(1L, 7L)).thenReturn(response("REQUEST_PARSING", "RUNNING"));
        when(progressSource.progress(7L)).thenReturn(Optional.empty());

        controller.stream(7L, authentication());

        assertThat(capture.await("event=chat.sse.closed", 3_000L)).isTrue();
        assertThat(capture.lines()).anySatisfy(line -> assertThat(line)
                .contains("reason=snapshot_failed"));
    }

    private PlanningProgress progress() {
        return PlanningProgress.of(
                7L, PlanningStage.COMPLETED, PlanningStatus.COMPLETED, "完成", LocalDateTime.now());
    }

    private PlanningProgressResponse response(String stage, String status) {
        return new PlanningProgressResponse(
                7L, stage, stage, status, status, 100, "进度", List.of(), LocalDateTime.now());
    }

    private Authentication authentication() {
        AuthenticatedUser user = new AuthenticatedUser(
                1L, "tester", "USER", "session-1", List.of("USER"), List.of("chat.use"));
        return new UsernamePasswordAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("chat.use")));
    }
}
