package com.travelagent.travelplanner.agent.application;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.agent.infrastructure.AgentEventStreamClient;
import com.travelagent.travelplanner.common.error.BusinessException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * run 事件的两件事：转推给浏览器、顺手把轨迹落库。
 *
 * <p>为什么要有这一层：前端只认 {@code /api}，不能直连 8100。Java 反向拉 Python 的
 * {@code /events}，一边把帧推给挂着的 {@link SseEmitter}，一边把 {@code agent.result}
 * 落进 {@code agent_traces}——轨迹不依赖浏览器在不在看，只要 {@link #track} 被调用过。</p>
 *
 * <p>进程内保存最近 200 帧用于"晚连上前端"的重放。这是体验层的缓冲，不是持久化：
 * 真要翻历史轨迹，查 {@code agent_traces}，别指望内存。</p>
 *
 * <p>多实例部署的已知缺口：事件流和 SseEmitter 都绑在单进程里，前端换了实例就断。
 * 上线前要么按 runId 做粘性路由，要么把事件改投 Redis/MQ。</p>
 */
@Service
public class AgentRunEventService {

    private static final Logger log = LoggerFactory.getLogger(AgentRunEventService.class);

    /** 每 run 保留的帧数，与 Python 侧环形缓冲同量级。 */
    private static final int RECENT_LIMIT = 200;

    /** JSON 解析目标类型。 */
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final AgentEventStreamClient streamClient;

    private final AgentTraceService traceService;

    private final ObjectMapper objectMapper;

    /** runId -> 正在等事件的浏览器连接。 */
    private final Map<String, List<SseEmitter>> subscribers = new ConcurrentHashMap<>();

    /** runId -> 最近若干帧，供后连上的前端补播。 */
    private final Map<String, Deque<Frame>> recent = new ConcurrentHashMap<>();

    /** runId -> tripId，落轨迹时要用。 */
    private final Map<String, String> tripOf = new ConcurrentHashMap<>();

    /** 正在拉流的 run，保证一个 run 只有一条上游连接。 */
    private final Set<String> pumping = ConcurrentHashMap.newKeySet();

    /**
     * 构造服务。
     *
     * @param streamClient 事件流客户端
     * @param traceService 轨迹落库服务
     * @param objectMapper JSON 解析器
     */
    public AgentRunEventService(AgentEventStreamClient streamClient,
                                AgentTraceService traceService,
                                ObjectMapper objectMapper) {
        this.streamClient = streamClient;
        this.traceService = traceService;
        this.objectMapper = objectMapper;
    }

    /**
     * 开始跟踪一个 run：拉上游事件流并落轨迹，与有没有前端在看无关。
     *
     * <p>重复调用是安全的，只有第一次真正起线程。</p>
     *
     * @param tripId 行程标识
     * @param runId run 标识
     */
    public void track(String tripId, String runId) {
        if (runId == null || runId.isBlank()) {
            return;
        }
        tripOf.put(runId, tripId == null ? "" : tripId);
        if (!pumping.add(runId)) {
            return;
        }
        Thread.ofVirtual().name("agent-events-" + runId).start(() -> pump(runId));
    }

    /**
     * 给前端挂一个事件流连接。
     *
     * @param tripId 行程标识
     * @param runId run 标识
     * @param lastSeq 前端已收到的最大 seq，用于补播；0 表示从头
     * @return SSE 连接，交给 Spring MVC 管理生命周期
     */
    public SseEmitter subscribe(String tripId, String runId, long lastSeq) {
        SseEmitter emitter = new SseEmitter(0L);
        emitter.onCompletion(() -> remove(runId, emitter));
        emitter.onTimeout(() -> remove(runId, emitter));
        emitter.onError(error -> remove(runId, emitter));
        subscribers.computeIfAbsent(runId, key -> new CopyOnWriteArrayList<>()).add(emitter);

        replay(runId, lastSeq, emitter);
        track(tripId, runId);
        return emitter;
    }

    /**
     * 把缓存的帧补播给刚连上的前端。
     *
     * @param runId run 标识
     * @param lastSeq 已收到的最大 seq
     * @param emitter 目标连接
     */
    private void replay(String runId, long lastSeq, SseEmitter emitter) {
        Deque<Frame> frames = recent.get(runId);
        if (frames == null) {
            return;
        }
        for (Frame frame : frames) {
            if (frame.seq() > lastSeq) {
                send(runId, emitter, frame);
            }
        }
    }

    /**
     * 拉上游事件流，直到 run 结束或出错。
     *
     * @param runId run 标识
     */
    private void pump(String runId) {
        String tripId = tripOf.getOrDefault(runId, "");
        try (AgentEventStreamClient.SseSource source = streamClient.open(runId)) {
            String data;
            while ((data = source.nextData()) != null) {
                onFrame(tripId, runId, data);
            }
            log.info("事件流结束 run={}", runId);
        } catch (BusinessException | IOException exc) {
            log.warn("事件流中断 run={}：{}", runId, exc.getMessage());
        } catch (RuntimeException exc) {
            log.error("事件流异常 run={}", runId, exc);
        } finally {
            finish(runId);
        }
    }

    /**
     * 处理一个帧：落轨迹、进缓冲、推给订阅者。
     *
     * @param tripId 行程标识
     * @param runId run 标识
     * @param data 帧载荷（JSON）
     */
    private void onFrame(String tripId, String runId, String data) {
        Map<String, Object> event;
        try {
            event = objectMapper.readValue(data, MAP_TYPE);
        } catch (IOException exc) {
            log.warn("事件不是合法 JSON，丢弃 run={}：{}", runId, exc.getMessage());
            return;
        }
        String type = String.valueOf(event.getOrDefault("type", ""));
        if ("heartbeat".equals(type)) {
            // 心跳不进缓冲也不落库，只用来撑住前端连接
            sendComment(runId);
            return;
        }
        if ("agent.result".equals(type) && !tripId.isBlank()) {
            traceService.recordAgentResult(tripId, runId, event);
        }

        long seq = asLong(event.get("seq"));
        Frame frame = new Frame(seq, data);
        Deque<Frame> frames = recent.computeIfAbsent(runId, key -> new ArrayDeque<>());
        synchronized (frames) {
            frames.addLast(frame);
            if (frames.size() > RECENT_LIMIT) {
                frames.removeFirst();
            }
        }

        List<SseEmitter> targets = subscribers.get(runId);
        if (targets != null) {
            for (SseEmitter emitter : targets) {
                send(runId, emitter, frame);
            }
        }
    }

    /**
     * 推一帧给单个连接，失败就把这条连接摘掉。
     *
     * @param runId run 标识
     * @param emitter 目标连接
     * @param frame 帧
     */
    private void send(String runId, SseEmitter emitter, Frame frame) {
        try {
            emitter.send(SseEmitter.event().id(String.valueOf(frame.seq())).data(frame.json()));
        } catch (IOException | IllegalStateException exc) {
            log.debug("前端连接已断开，移除 run={}：{}", runId, exc.getMessage());
            remove(runId, emitter);
        }
    }

    /**
     * 给所有连接发一个注释帧，避免中间件把长连接判死。
     *
     * @param runId run 标识
     */
    private void sendComment(String runId) {
        List<SseEmitter> targets = subscribers.get(runId);
        if (targets == null) {
            return;
        }
        for (SseEmitter emitter : targets) {
            try {
                emitter.send(SseEmitter.event().comment("keepalive"));
            } catch (IOException | IllegalStateException exc) {
                remove(runId, emitter);
            }
        }
    }

    /**
     * 移除一条连接。
     *
     * @param runId run 标识
     * @param emitter 目标连接
     */
    private void remove(String runId, SseEmitter emitter) {
        List<SseEmitter> targets = subscribers.get(runId);
        if (targets != null) {
            targets.remove(emitter);
        }
    }

    /**
     * run 收尾：关掉所有连接并清掉内存状态。
     *
     * @param runId run 标识
     */
    private void finish(String runId) {
        pumping.remove(runId);
        List<SseEmitter> targets = subscribers.remove(runId);
        if (targets != null) {
            for (SseEmitter emitter : targets) {
                emitter.complete();
            }
        }
        recent.remove(runId);
        tripOf.remove(runId);
    }

    /**
     * 事件里的 seq 可能是数字也可能是字符串，统一成 long。
     *
     * @param value 原值
     * @return seq，取不到为 0
     */
    private long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    /**
     * 缓冲里的一帧：seq 用于补播去重，json 是原样转发给前端的文本。
     *
     * @param seq 序号
     * @param json 事件 JSON
     */
    record Frame(long seq, String json) {
    }
}
