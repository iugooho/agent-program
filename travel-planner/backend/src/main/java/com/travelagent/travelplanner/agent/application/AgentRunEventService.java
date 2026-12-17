package com.travelagent.travelplanner.agent.application;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.agent.infrastructure.AgentEventStreamClient;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.runtime.application.RuntimeEventService;
import com.travelagent.travelplanner.stats.application.StatsEventRecorder;
import com.travelagent.travelplanner.stats.domain.StatsModels.DegradeReason;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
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

    /** run 收尾后缓冲的保留时长：留给"慢半拍才连上"的前端做补播。 */
    private static final long REPLAY_GRACE_SECONDS = 300;

    /** JSON 解析目标类型。 */
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final AgentEventStreamClient streamClient;

    private final AgentTraceService traceService;

    private final ObjectMapper objectMapper;

    /** 规划会话：run 收尾时把"这一轮聊了什么"回写到会话里，规划页历史才有内容。 */
    private final PlanningSessionService planningSessionService;

    /** 大屏统计：异步 run 成功后记一次行程生成。 */
    private final StatsEventRecorder statsEventRecorder;

    /** 统一运行事件：Python 工具/Agent 事件写一份到 runtime_events，供后台运行日志查询。 */
    private final RuntimeEventService runtimeEventService;

    /**
     * 成稿落库入口：run 正常收尾后主动写一版行程。
     *
     * <p>只靠 agent 的 HTTP 完稿回调是不够的——那需要 Python 侧愿意回调，且回调到达时进程还活着。
     * 事件流这边在 {@code run.end} 就能确定"生成成功"，此时 agent 内存里还有成稿，拉一次最可靠。</p>
     */
    private final AgentRunCompletionService completionService;

    /** 成稿落库线程池：拉成稿 + 写库不该占着事件流线程。 */
    private final TaskExecutor itineraryPersistExecutor;

    /** runId -> 本轮准备回写会话的助手文本（取最后一条 answer/clarify/itinerary/error）。 */
    private final Map<String, String> pendingReply = new ConcurrentHashMap<>();

    /** runId -> 成稿首站城市，成功收尾时写入热门目的地。 */
    private final Map<String, String> pendingDestination = new ConcurrentHashMap<>();

    /** runId -> 正在等事件的浏览器连接。 */
    private final Map<String, List<SseEmitter>> subscribers = new ConcurrentHashMap<>();

    /** runId -> 最近若干帧，供后连上的前端补播。 */
    private final Map<String, Deque<Frame>> recent = new ConcurrentHashMap<>();

    /** runId -> tripId，落轨迹时要用。 */
    private final Map<String, String> tripOf = new ConcurrentHashMap<>();

    /** runId -> 开始跟踪时间，用于统计完整规划耗时。 */
    private final Map<String, Long> startedAt = new ConcurrentHashMap<>();

    /** 正在拉流的 run，保证一个 run 只有一条上游连接。 */
    private final Set<String> pumping = ConcurrentHashMap.newKeySet();

    /** 已收尾的 run：缓冲还在保留期内，晚到的前端只能补播、不能再起上游连接。 */
    private final Set<String> finished = ConcurrentHashMap.newKeySet();

    /** 收尾后延迟清理内存缓冲的定时器，避免请求线程里 sleep。 */
    private final ScheduledExecutorService cleaner = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "agent-events-cleanup");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * 构造服务。
     *
     * @param streamClient 事件流客户端
     * @param traceService 轨迹落库服务
     * @param objectMapper JSON 解析器
     * @param planningSessionService 规划会话落库服务
     * @param statsEventRecorder 大屏统计埋点
     * @param runtimeEventService 统一运行事件写入
     * @param completionService 成稿落库入口
     * @param itineraryPersistExecutor 成稿落库线程池
     */
    public AgentRunEventService(AgentEventStreamClient streamClient,
                                AgentTraceService traceService,
                                ObjectMapper objectMapper,
                                PlanningSessionService planningSessionService,
                                StatsEventRecorder statsEventRecorder,
                                RuntimeEventService runtimeEventService,
                                AgentRunCompletionService completionService,
                                @Qualifier("itineraryPersistTaskExecutor") TaskExecutor itineraryPersistExecutor) {
        this.streamClient = streamClient;
        this.traceService = traceService;
        this.objectMapper = objectMapper;
        this.planningSessionService = planningSessionService;
        this.statsEventRecorder = statsEventRecorder;
        this.runtimeEventService = runtimeEventService;
        this.completionService = completionService;
        this.itineraryPersistExecutor = itineraryPersistExecutor;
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
        startedAt.putIfAbsent(runId, System.currentTimeMillis());
        // 已经收尾的 run 不再拉上游：缓冲还在，前端进来只补播（见 subscribe）
        if (finished.contains(runId)) {
            return;
        }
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
        // run 已经跑完（对话类回复往往几毫秒就结束）：补播完就收流，
        // 否则前端会一直挂着等一个永远不会来的事件，界面停在"0 帧"
        if (finished.contains(runId)) {
            emitter.complete();
        }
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
            Long traceId = traceService.recordAgentResult(tripId, runId, event);
            runtimeEventService.recordAgentStep(tripId, runId, event, traceId);
            recordAgentStep(runId, event);
            recordAgentDegraded(tripId, runId, event);
        } else if ("tool.result".equals(type) && !tripId.isBlank()) {
            // 工具调用单独记一行：排查"这一步为什么慢/为什么答得不对"时先看它调了什么
            Long traceId = traceService.recordToolResult(tripId, runId, event);
            runtimeEventService.recordToolCall(tripId, runId, event, traceId);
            recordToolMetric(tripId, runId, event);
        }
        captureReply(runId, type, event);
        if ("run.end".equals(type)) {
            flushReply(tripId, runId, event);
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
     * 记住本轮"该回给用户的话"。
     *
     * <p>只取最后一条：一轮里 clarify 之后可能还有 answer，以最终结果为准。</p>
     *
     * @param runId run 标识
     * @param type 事件类型
     * @param event 事件载荷
     */
    private void captureReply(String runId, String type, Map<String, Object> event) {
        switch (type) {
            case "answer" -> {
                String text = asString(event.get("text"));
                if (!text.isBlank()) {
                    pendingReply.put(runId, text);
                }
            }
            case "clarify" -> pendingReply.put(runId, clarifyText(event.get("questions")));
            case "itinerary" -> {
                pendingReply.put(runId, itineraryText(event));
                String destination = asString(event.get("destination"));
                if (!destination.isBlank()) {
                    pendingDestination.put(runId, destination);
                }
            }
            case "error" -> pendingReply.put(runId, "生成失败：" + asString(event.get("message")));
            default -> {
                // 其余事件（run.start / step.* / heartbeat）不构成对话内容
            }
        }
    }

    /**
     * run 收尾时把本轮回复写进规划会话。
     *
     * <p>写库失败只记 warn：对话记录是体验增强，不能反过来把已经跑完的 run 判死。</p>
     *
     * @param tripId 行程标识
     * @param runId run 标识
     * @param event run.end 载荷
     */
    private void flushReply(String tripId, String runId, Map<String, Object> event) {
        String text = pendingReply.remove(runId);
        String status = asString(event.get("status"));
        recordCompletedTrip(runId, status);
        persistItinerary(tripId, runId, status);
        boolean failed = "failed".equals(status) || "cancelled".equals(status);
        if (text == null || text.isBlank()) {
            text = switch (status) {
                case "completed" -> "行程已生成，可在右侧查看完整方案。";
                case "clarify" -> "还需要补充一些信息，请看下面的追问。";
                case "cancelled" -> "本轮已取消。";
                case "failed" -> "本轮生成失败，请换个说法重试。";
                default -> "已完成。";
            };
        }
        if (tripId == null || tripId.isBlank()) {
            log.debug("规划会话回写跳过：tripId 为空 run={}", runId);
            return;
        }
        try {
            log.debug("规划会话回写 trip={} run={} status={} text={}", tripId, runId, status, text);
            planningSessionService.recordAssistantForTrip(tripId, text, failed);
        } catch (RuntimeException exc) {
            log.warn("规划会话回写失败 trip={}：{}", tripId, exc.getMessage());
        }
    }

    /**
     * 把成稿写进库，交给独立线程池，不阻塞事件流收尾。
     *
     * <p>只有 {@code completed} 才落库：追问、失败、取消都没有成稿，写进去只会产生空版本。
     * 落库失败只记 warn——用户这一轮的结果该正常显示，不能因为写库出问题就把 run 判死。</p>
     *
     * @param tripId 行程标识
     * @param runId run 标识
     * @param status run 终态
     */
    private void persistItinerary(String tripId, String runId, String status) {
        if (!"completed".equals(status)) {
            return;
        }
        String normalizedTripId = tripId == null ? "" : tripId;
        try {
            itineraryPersistExecutor.execute(() -> {
                try {
                    // 成稿 JSON 交给 handler 自己按 runId 补拉：事件里的 itinerary 帧只有摘要
                    completionService.complete(
                            new AgentRunCompletion(runId, normalizedTripId, status, null, null, null));
                } catch (RuntimeException exception) {
                    log.warn("成稿落库失败 trip={} run={}：{}", normalizedTripId, runId, exception.getMessage());
                }
            });
        } catch (RuntimeException exception) {
            log.warn("成稿落库任务提交失败 trip={} run={}：{}", normalizedTripId, runId, exception.getMessage());
        }
    }

    /** 只有完成态计为「生成行程」，失败、取消和追问都不计入。 */
    private void recordCompletedTrip(String runId, String status) {
        Long begin = startedAt.remove(runId);
        String destination = pendingDestination.remove(runId);
        if (!"completed".equals(status)) {
            return;
        }
        try {
            long elapsed = begin == null ? 0 : System.currentTimeMillis() - begin;
            int durationMs = (int) Math.min(Integer.MAX_VALUE, Math.max(1, elapsed));
            statsEventRecorder.recordTripGenerated(destination, durationMs, null);
        } catch (RuntimeException exception) {
            log.warn("生成行程统计埋点失败：{}", exception.getMessage());
        }
    }

    /** 智能体每个节点都记一次环节耗时，历史轨迹由 V32 回填。 */
    private void recordAgentStep(String runId, Map<String, Object> event) {
        String agent = asString(event.get("agent"));
        if (agent.isBlank()) {
            return;
        }
        String status = asString(event.get("status")).toLowerCase();
        boolean success = !status.contains("fail") && !status.contains("error");
        int durationMs = (int) Math.min(Integer.MAX_VALUE, Math.max(0, asLong(event.get("ms"))));
        try {
            statsEventRecorder.recordAgentStep(agent, durationMs, success);
        } catch (RuntimeException exception) {
            log.warn("智能体环节埋点失败 run={}：{}", runId, exception.getMessage());
        }
    }

    /** 工具事件按实际状态记录成功率与降级次数，原因结构化落库。 */
    private void recordToolMetric(String tripId, String runId, Map<String, Object> event) {
        String tool = asString(event.get("agent"));
        if (tool.isBlank()) {
            return;
        }
        String status = asString(event.get("status")).toLowerCase();
        boolean degraded = status.contains("degraded");
        boolean success = !status.contains("fail") && !status.contains("error");
        int durationMs = (int) Math.min(Integer.MAX_VALUE, Math.max(0, asLong(event.get("ms"))));
        try {
            statsEventRecorder.recordToolCalled(tool, success, degraded, durationMs,
                    degradeReason(tripId, runId, event));
        } catch (RuntimeException exception) {
            log.warn("工具统计埋点失败 run={}：{}", runId, exception.getMessage());
        }
    }

    /** 智能体自身降级单独计数，不拉低工具调用成功率。 */
    private void recordAgentDegraded(String tripId, String runId, Map<String, Object> event) {
        String status = asString(event.get("status")).toLowerCase();
        if (!status.contains("degraded")) {
            return;
        }
        String agent = asString(event.get("agent"));
        int durationMs = (int) Math.min(Integer.MAX_VALUE, Math.max(0, asLong(event.get("ms"))));
        try {
            statsEventRecorder.recordDegraded(agent, durationMs, degradeReason(tripId, runId, event));
        } catch (RuntimeException exception) {
            log.warn("智能体降级埋点失败 run={}：{}", runId, exception.getMessage());
        }
    }

    /**
     * 从事件帧抽取结构化降级原因。
     *
     * @param tripId 行程标识（Java 侧已知，帧里不一定带）
     * @param runId run 标识
     * @param event 事件载荷
     * @return 原因上下文（字段可能为 null）
     */
    private DegradeReason degradeReason(String tripId, String runId, Map<String, Object> event) {
        return new DegradeReason(
                blankToNull(asString(event.get("reason_code"))),
                blankToNull(asString(event.get("reason"))),
                blankToNull(asString(event.get("error_code"))),
                blankToNull(asString(event.get("source"))),
                blankToNull(asString(event.get("fallback_action"))),
                runId,
                blankToNull(tripId),
                blankToNull(asString(event.get("request_id"))),
                event.get("attempt") instanceof Number number ? number.intValue() : null);
    }

    /**
     * 空白转 null。
     *
     * @param value 原文
     * @return 去空白文本，空白返回 null
     */
    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * 把追问列表压成一句可读的话。
     *
     * @param questions 追问事件里的 questions 字段
     * @return 文本
     */
    private String clarifyText(Object questions) {
        if (!(questions instanceof List<?> list) || list.isEmpty()) {
            return "还需要补充一些信息。";
        }
        StringBuilder builder = new StringBuilder("还需要确认：");
        for (int index = 0; index < list.size(); index++) {
            Object item = list.get(index);
            String text = item instanceof Map<?, ?> map
                    ? asString(map.get("question")).isBlank()
                        ? asString(map.get("text"))
                        : asString(map.get("question"))
                    : asString(item);
            if (text.isBlank()) {
                continue;
            }
            if (builder.length() > "还需要确认：".length()) {
                builder.append("；");
            }
            builder.append(text);
        }
        return builder.toString();
    }

    /**
     * 把成稿事件压成一句摘要：标题 + 天数 + 预估花费。
     *
     * @param event itinerary 事件载荷
     * @return 文本
     */
    private String itineraryText(Map<String, Object> event) {
        String title = asString(event.get("title"));
        long days = asLong(event.get("days"));
        long total = asLong(event.get("estimated_total"));
        StringBuilder builder = new StringBuilder("行程已生成");
        if (!title.isBlank()) {
            builder.append("《").append(title).append("》");
        }
        if (days > 0) {
            builder.append("：").append(days).append(" 天");
        }
        if (total > 0) {
            builder.append("，预估 ¥").append(total);
        }
        return builder.append("，可在右侧查看完整方案。").toString();
    }

    /**
     * 安全转字符串。
     *
     * @param value 原值
     * @return 字符串，null 转空串
     */
    private String asString(Object value) {
        return value == null ? "" : String.valueOf(value);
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
        startedAt.remove(runId);
        pendingDestination.remove(runId);
        finished.add(runId);
        List<SseEmitter> targets = subscribers.remove(runId);
        if (targets != null) {
            for (SseEmitter emitter : targets) {
                emitter.complete();
            }
        }
        // 缓冲不立刻清：晚几百毫秒才连上的前端还要靠它补播完整轨迹
        cleaner.schedule(() -> {
            recent.remove(runId);
            tripOf.remove(runId);
            finished.remove(runId);
        }, REPLAY_GRACE_SECONDS, TimeUnit.SECONDS);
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

