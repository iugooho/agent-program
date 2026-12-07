package com.travelagent.travelplanner.chat.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.chat.application.ChatLogs;
import com.travelagent.travelplanner.chat.application.PlanningProgressSource;
import com.travelagent.travelplanner.chat.application.TripPlanningService;
import com.travelagent.travelplanner.chat.config.ChatProperties;
import com.travelagent.travelplanner.chat.domain.PlanningProgress;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.common.request.RequestContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 规划进度的 SSE 通道。
 *
 * <p>事件协议：{@code ready} → 若干 {@code progress} → {@code done}，期间用 SSE 注释做心跳。
 * 进度是状态快照而不是增量，所以断线重连只需按 tripId 重新订阅，服务端直接推当前快照，
 * 不用回放历史事件。</p>
 *
 * <p>订阅建立与结束都写结构化日志（{@link ChatLogs}），打开时带上当时的阶段，
 * 结束原因区分正常完成、客户端断开、超时和发送失败；因为进度流是快照式的，
 * 重连在日志里表现为一次新的 {@code opened}，不带 Last-Event-ID。</p>
 */
@RestController
@RequestMapping("/api/v1/trips")
@PreAuthorize("hasAuthority('chat.use')")
@Tag(name = "实时对话", description = "旅行规划多轮对话、消息历史与流式回复")
public class TripStreamController {

    private static final Logger log = LoggerFactory.getLogger(TripStreamController.class);
    private static final long DEFAULT_TIMEOUT_MILLIS = 300_000L;
    private static final long DEFAULT_HEARTBEAT_MILLIS = 15_000L;
    private static final long DEFAULT_POLL_MILLIS = 1_000L;

    private final TripPlanningService tripPlanningService;
    private final PlanningProgressSource progressSource;
    private final ChatProperties properties;
    private final ObjectMapper objectMapper;
    private final ScheduledExecutorService planningScheduler;

    /**
     * 创建进度流接口。
     *
     * @param tripPlanningService 规划入口服务
     * @param progressSource 进度数据源
     * @param properties 对话配置
     * @param objectMapper JSON 工具
     * @param planningScheduler 进度轮询调度器
     */
    public TripStreamController(
            TripPlanningService tripPlanningService,
            PlanningProgressSource progressSource,
            ChatProperties properties,
            ObjectMapper objectMapper,
            @Qualifier("planningScheduler") ScheduledExecutorService planningScheduler) {
        this.tripPlanningService = tripPlanningService;
        this.progressSource = progressSource;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.planningScheduler = planningScheduler;
    }

    /**
     * 订阅一次规划的七段进度。
     *
     * <p>EventSource 不能带 Authorization 头，前端因此用 fetch + ReadableStream 读这条流，
     * 断开后按 tripId 重新订阅即可恢复。</p>
     *
     * @param tripId 规划请求主键
     * @param authentication 当前认证信息
     * @return SSE 通道
     */
    @GetMapping("/{tripId}/stream")
    @Operation(
            summary = "订阅规划进度",
            description = "text/event-stream，事件名：ready / progress / done",
            responses = @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "200",
                    description = "SSE 事件流",
                    content = @io.swagger.v3.oas.annotations.media.Content(
                            mediaType = "text/event-stream")))
    public SseEmitter stream(
            @PathVariable long tripId,
            Authentication authentication) {
        long userId = currentUser(authentication).id();
        // 提前做归属校验：不存在的 trip 直接返回 404，不建立空流。
        PlanningProgressResponse initial = tripPlanningService.progress(userId, tripId);
        ProgressSession session = new ProgressSession(
                tripId, userId, millis(properties.streamTimeout()), RequestContext.currentRequestId());
        ChatLogs.progressStreamOpened(userId, tripId, initial.stage(), initial.status());
        planningScheduler.execute(() -> session.runInRequest(() -> {
            try {
                session.start();
            } catch (RuntimeException exception) {
                log.warn("规划进度流初始化失败 tripId={}", tripId, exception);
                session.finish(ChatLogs.SSE_ERROR);
            }
        }));
        return session.emitter();
    }

    private long millis(Duration value) {
        return value == null ? DEFAULT_TIMEOUT_MILLIS : Math.max(1_000L, value.toMillis());
    }

    private AuthenticatedUser currentUser(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new BusinessException(ErrorCode.UNAUTHENTICATED);
        }
        return user;
    }

    /** 一次进度订阅的生命周期：推送快照、心跳与终止。 */
    private final class ProgressSession {

        private final long tripId;
        private final long userId;
        private final String requestId;
        private final SseEmitter emitter;
        private final AtomicBoolean finished = new AtomicBoolean();
        private final AtomicInteger sequence = new AtomicInteger();
        private final AtomicLong sentEvents = new AtomicLong();
        private final long startedAtMillis = System.currentTimeMillis();
        private volatile PlanningProgress last;
        private volatile long lastHeartbeatAt = System.currentTimeMillis();
        private volatile ScheduledFuture<?> task;

        private ProgressSession(long tripId, long userId, long timeout, String requestId) {
            this.tripId = tripId;
            this.userId = userId;
            this.requestId = requestId;
            this.emitter = new SseEmitter(timeout);
            this.emitter.onTimeout(() -> finish(ChatLogs.SSE_TIMEOUT));
            this.emitter.onError(ignored -> finish(ChatLogs.SSE_ERROR));
            this.emitter.onCompletion(() -> finish(ChatLogs.SSE_CLIENT_CLOSED));
        }

        private void runInRequest(Runnable action) {
            RequestContext.runWith(requestId, action);
        }

        private SseEmitter emitter() {
            return emitter;
        }

        private void start() {
            sendEvent("ready", null, Map.of("tripId", tripId));
            pushSnapshot(true);
            if (finished.get()) {
                return;
            }
            long pollMillis = Math.max(200L, millis(properties.progressPollInterval()));
            long heartbeatMillis = Math.max(1_000L, millis(properties.heartbeatInterval()));
            task = planningScheduler.scheduleWithFixedDelay(
                    () -> runInRequest(() -> tick(heartbeatMillis)),
                    pollMillis,
                    pollMillis,
                    TimeUnit.MILLISECONDS);
        }

        private void tick(long heartbeatMillis) {
            if (finished.get()) {
                return;
            }
            try {
                pushSnapshot(false);
                long now = System.currentTimeMillis();
                if (now - lastHeartbeatAt >= heartbeatMillis) {
                    sendComment();
                    lastHeartbeatAt = now;
                }
            } catch (RuntimeException exception) {
                log.warn("规划进度推送失败 tripId={}", tripId, exception);
                finish(ChatLogs.SSE_ERROR);
            }
        }

        private void pushSnapshot(boolean force) {
            PlanningProgress current = progressSource.progress(tripId).orElse(null);
            if (current == null) {
                sendEvent("error", null, new ChatStreamErrorEvent(
                        ErrorCode.TRIP_REQUEST_NOT_FOUND.code(),
                        ErrorCode.TRIP_REQUEST_NOT_FOUND.message()));
                finish(ChatLogs.SSE_SNAPSHOT_FAILED);
                return;
            }
            if (!force && current.equals(last)) {
                return;
            }
            last = current;
            PlanningProgressResponse payload = PlanningProgressResponse.from(current);
            sendEvent("progress", (long) sequence.incrementAndGet(), payload);
            if (current.status().terminal()) {
                sendEvent("done", (long) sequence.incrementAndGet(), payload);
                finish(ChatLogs.SSE_COMPLETED);
            }
        }

        private void sendComment() {
            if (finished.get()) {
                return;
            }
            try {
                emitter.send(SseEmitter.event().comment("keepalive"));
            } catch (IOException | IllegalStateException exception) {
                log.debug("规划进度心跳发送失败 tripId={}", tripId, exception);
                finish(ChatLogs.SSE_SEND_FAILED);
            }
        }

        private void sendEvent(String name, Long id, Object data) {
            if (finished.get()) {
                return;
            }
            try {
                SseEmitter.SseEventBuilder builder = SseEmitter.event().name(name);
                if (id != null) {
                    builder.id(Long.toString(id));
                }
                builder.data(objectMapper.writeValueAsString(data));
                emitter.send(builder);
                sentEvents.incrementAndGet();
            } catch (IOException | IllegalStateException exception) {
                log.debug("规划进度流发送失败 tripId={}", tripId, exception);
                finish(ChatLogs.SSE_SEND_FAILED);
            }
        }

        private void finish(String reason) {
            if (!finished.compareAndSet(false, true)) {
                return;
            }
            ScheduledFuture<?> scheduled = task;
            if (scheduled != null) {
                scheduled.cancel(false);
            }
            try {
                emitter.complete();
            } catch (IllegalStateException ignored) {
                // 已经完成或超时，无需重复处理。
            }
            long durationMillis = System.currentTimeMillis() - startedAtMillis;
            runInRequest(() -> ChatLogs.progressStreamClosed(
                    userId, tripId, reason, durationMillis, sentEvents.get()));
        }
    }
}
