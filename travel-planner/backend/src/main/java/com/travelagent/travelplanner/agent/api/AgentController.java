package com.travelagent.travelplanner.agent.api;

import com.travelagent.travelplanner.agent.api.dto.AgentItineraryResponse;
import com.travelagent.travelplanner.agent.api.dto.AgentRunAcceptedResponse;
import com.travelagent.travelplanner.agent.api.dto.AgentRunStatusResponse;
import com.travelagent.travelplanner.agent.api.dto.GenerateTripRequest;
import com.travelagent.travelplanner.agent.api.dto.PlanningHistoryView;
import com.travelagent.travelplanner.agent.api.dto.PlanningSessionView;
import com.travelagent.travelplanner.agent.api.dto.ResumeAgentRunRequest;
import com.travelagent.travelplanner.agent.api.dto.ReworkItineraryRequest;
import com.travelagent.travelplanner.agent.application.AgentRunEventService;
import com.travelagent.travelplanner.agent.application.AgentRunService;
import com.travelagent.travelplanner.agent.application.PlanningSessionService;
import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.stats.application.StatsEventRecorder;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 行程生成的对外接口。
 *
 * <p>契约里只保留"用户视角"的四个动作：生成、补参续跑、取消、查状态。调试类接口
 * （轨迹回放、Prompt 配置）走 {@code /internal/**}，不对外暴露，也不进 openapi.json。</p>
 *
 * <p>生成是异步的：接口立刻回 202 + runId，进度通过 Java 转推的 SSE 事件给前端；
 * 真正的交付保证是 Python 的 complete 回调，不是 SSE。</p>
 */
@RestController
@RequestMapping("/api/v1/trips")
@Validated
@Tag(name = "行程生成", description = "LangGraph 多 Agent 行程生成")
public class AgentController {

    private static final Logger log = LoggerFactory.getLogger(AgentController.class);

    private final AgentRunService agentRunService;

    private final AgentRunEventService agentRunEventService;

    private final PlanningSessionService planningSessionService;

    private final StatsEventRecorder statsEventRecorder;

    /**
     * 构造控制器。
     *
     * @param agentRunService 行程生成应用服务
     * @param agentRunEventService 事件转推与轨迹落库服务
     * @param planningSessionService 规划会话落库服务
     * @param statsEventRecorder 大屏统计埋点
     */
    public AgentController(AgentRunService agentRunService,
                           AgentRunEventService agentRunEventService,
                           PlanningSessionService planningSessionService,
                           StatsEventRecorder statsEventRecorder) {
        this.agentRunService = agentRunService;
        this.agentRunEventService = agentRunEventService;
        this.planningSessionService = planningSessionService;
        this.statsEventRecorder = statsEventRecorder;
    }

    /**
     * 触发行程生成。
     *
     * <p>重复调用同一个 tripId 时，智能体侧会返回 409/2205，保证"重复 generate 只产生一个版本"。
     * 这里不做去重，因为进程内去重挡不住多实例部署。</p>
     *
     * <p>生成前先把这一轮用户输入写进规划会话：规划页左侧的会话历史就是靠它长出来的。</p>
     *
     * @param tripId 行程 ID
     * @param request 生成请求
     * @param servletRequest 用于取当前用户，未登录时为空
     * @return 202 受理结果
     */
    @PreAuthorize("hasAuthority('trip.create')")
    @PostMapping("/{tripId}/generate")
    @Operation(summary = "触发行程生成", description = "异步：返回 runId，进度由事件流推送")
    public ResponseEntity<ApiResponse<AgentRunAcceptedResponse>> generate(
            @PathVariable @NotBlank @Size(max = 64) String tripId,
            @Valid @RequestBody GenerateTripRequest request,
            HttpServletRequest servletRequest) {
        Long currentUserId = currentUserId();
        String userId = currentUserId == null ? "" : String.valueOf(currentUserId);
        long conversationId = rememberUserInput(tripId, request.conversationId(), request.query());
        AgentRunAcceptedResponse accepted = agentRunService.start(tripId, request, userId, clientIpOf(servletRequest));
        recordConversationStarted(currentUserId());
        // 立刻跟踪事件流：轨迹落库不该取决于"用户有没有打开进度页"
        agentRunEventService.track(tripId, accepted.runId());
        rememberRun(tripId, accepted.runId());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(accepted));
    }

    /**
     * 列出当前用户的规划会话（左侧历史列表）。
     *
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 会话摘要
     */
    @PreAuthorize("hasAuthority('trip.read')")
    @GetMapping("/planning-sessions")
    @Operation(summary = "规划会话列表", description = "规划页左侧历史，最近活跃在前")
    public ApiResponse<List<PlanningSessionView>> planningSessions(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        long userId = requireCurrentUserId();
        int safeSize = Math.max(1, Math.min(size, 100));
        int safePage = Math.max(1, page);
        List<PlanningSessionService.Summary> summaries =
                planningSessionService.list(userId, safeSize, (safePage - 1) * safeSize);
        List<PlanningSessionView> views = new ArrayList<>(summaries.size());
        for (PlanningSessionService.Summary summary : summaries) {
            views.add(new PlanningSessionView(
                    summary.conversationId(),
                    summary.threadId(),
                    summary.tripId(),
                    summary.title(),
                    summary.latestRunId(),
                    summary.messageCount(),
                    summary.lastMessagePreview(),
                    summary.lastMessageTime()));
        }
        return ApiResponse.ok(views);
    }

    /**
     * 取一个规划会话的历史，用于重进会话时恢复整屏对话。
     *
     * @param tripId 行程 ID
     * @return 会话 id + 消息 + 最近 run
     */
    @PreAuthorize("hasAuthority('trip.read')")
    @GetMapping("/{tripId}/history")
    @Operation(summary = "规划会话历史", description = "重进会话时恢复对话；latestRunId 用于取成稿")
    public ApiResponse<PlanningHistoryView> history(
            @PathVariable @NotBlank @Size(max = 64) String tripId) {
        long userId = requireCurrentUserId();
        PlanningSessionService.History history = planningSessionService.history(userId, tripId);
        List<PlanningHistoryView.PlanningMessageView> messages = new ArrayList<>(history.messages().size());
        for (PlanningSessionService.HistoryMessage message : history.messages()) {
            messages.add(new PlanningHistoryView.PlanningMessageView(
                    message.id(),
                    message.role(),
                    message.content(),
                    message.status(),
                    message.createTime()));
        }
        return ApiResponse.ok(new PlanningHistoryView(
                history.conversationId(), history.tripId(), history.latestRunId(), messages));
    }

    /**
     * 删除一个规划会话。
     *
     * @param tripId 行程 ID
     * @return 无内容
     */
    @PreAuthorize("hasAuthority('trip.delete')")
    @DeleteMapping("/{tripId}/history")
    @Operation(summary = "删除规划会话", description = "软删除，消息随会话一起隐藏")
    public ApiResponse<Void> deleteHistory(@PathVariable @NotBlank @Size(max = 64) String tripId) {
        long userId = requireCurrentUserId();
        planningSessionService.delete(userId, tripId);
        return ApiResponse.ok(null);
    }

    /**
     * 补参续跑：缺参追问后把用户补充的字段回灌。
     *
     * @param tripId 行程 ID
     * @param runId run 标识
     * @param request 补参请求
     * @return 202 受理结果
     */
    @PreAuthorize("hasAuthority('trip.create')")
    @PostMapping("/{tripId}/runs/{runId}/resume")
    @Operation(summary = "补参续跑", description = "用于缺参追问后的断点续跑")
    public ResponseEntity<ApiResponse<AgentRunAcceptedResponse>> resume(
            @PathVariable @NotBlank @Size(max = 64) String tripId,
            @PathVariable @NotBlank @Size(max = 64) String runId,
            @Valid @RequestBody ResumeAgentRunRequest request) {
        requireRunOwner(tripId);
        AgentRunAcceptedResponse accepted = agentRunService.resume(runId, request);
        agentRunEventService.track(tripId, accepted.runId());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(accepted));
    }

    /**
     * 取消一个 run。
     *
     * @param tripId 行程 ID
     * @param runId run 标识
     * @return 202 受理结果
     */
    @PreAuthorize("hasAuthority('trip.create')")
    @PostMapping("/{tripId}/runs/{runId}/cancel")
    @Operation(summary = "取消生成", description = "用户主动中止，已产出的事件仍可回放")
    public ResponseEntity<ApiResponse<AgentRunAcceptedResponse>> cancel(
            @PathVariable @NotBlank @Size(max = 64) String tripId,
            @PathVariable @NotBlank @Size(max = 64) String runId) {
        requireRunOwner(tripId);
        AgentRunAcceptedResponse accepted = agentRunService.cancel(runId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(accepted));
    }

    /**
     * 查询 run 状态：事件流断掉后前端可以退化为轮询。
     *
     * @param tripId 行程 ID
     * @param runId run 标识
     * @return run 状态
     */
    @PreAuthorize("hasAuthority('trip.read')")
    @GetMapping("/{tripId}/runs/{runId}")
    @Operation(summary = "查询 run 状态", description = "SSE 不可用时的兜底轮询")
    public ApiResponse<AgentRunStatusResponse> status(
            @PathVariable @NotBlank @Size(max = 64) String tripId,
            @PathVariable @NotBlank @Size(max = 64) String runId) {
        requireRunOwner(tripId);
        return ApiResponse.ok(agentRunService.status(runId));
    }

    /**
     * 取 run 的完整成稿。
     *
     * @param tripId 行程 ID
     * @param runId run 标识
     * @return 状态 + itinerary（未完成时 itinerary 为 null）
     */
    @PreAuthorize("hasAuthority('trip.read')")
    @GetMapping("/{tripId}/runs/{runId}/itinerary")
    @Operation(summary = "查询行程成稿", description = "run 结束后取完整 itinerary；未完成时 itinerary 为空")
    public ApiResponse<AgentItineraryResponse> itinerary(
            @PathVariable @NotBlank @Size(max = 64) String tripId,
            @PathVariable @NotBlank @Size(max = 64) String runId) {
        long userId = requireRunOwner(tripId);
        return ApiResponse.ok(agentRunService.itinerary(tripId, runId, userId));
    }

    /**
     * 取这次 run 用到的知识库节点。
     *
     * <p>重开历史会话时右栏要恢复"当时查到了什么"：命中原本只活在 SSE 事件流里，
     * 事件缓冲随 run 结束/服务重启就没了，只能按 runId 回 agent 的台账再取一次。</p>
     *
     * @param tripId 行程 ID
     * @param runId run 标识
     * @return {calls, available, hits[]}
     */
    @PreAuthorize("hasAuthority('trip.read')")
    @GetMapping("/{tripId}/runs/{runId}/knowledge")
    @Operation(summary = "查询知识库命中", description = "历史会话回放时恢复右栏命中的节点")
    public ApiResponse<Map<String, Object>> knowledge(
            @PathVariable @NotBlank @Size(max = 64) String tripId,
            @PathVariable @NotBlank @Size(max = 64) String runId) {
        requireRunOwner(tripId);
        return ApiResponse.ok(agentRunService.knowledge(runId));
    }

    /**
     * 手动改稿后重排：增删景点、调整顺序、换酒店。
     *
     * <p>同步返回重排后的完整成稿，前端直接用它替换当前稿即可。</p>
     *
     * @param tripId 行程 ID
     * @param runId run 标识
     * @param request 改完之后的每日安排与目标酒店
     * @return 重排后的成稿
     */
    @PreAuthorize("hasAuthority('trip.update')")
    @PutMapping("/{tripId}/runs/{runId}/itinerary")
    @Operation(summary = "手动改稿后重排", description = "增删景点、调序、换酒店，时间与费用由 agent 重算")
    public ApiResponse<AgentItineraryResponse> rework(
            @PathVariable @NotBlank @Size(max = 64) String tripId,
            @PathVariable @NotBlank @Size(max = 64) String runId,
            @Valid @RequestBody ReworkItineraryRequest request) {
        requireRunOwner(tripId);
        return ApiResponse.ok(agentRunService.rework(runId, request));
    }

    /**
     * 订阅 run 的事件流（SSE）。
     *
     * <p>断线重连时带上最后收到的 seq，Java 会用进程内缓冲补播差量；
     * 缓冲只有最近 200 帧，更早的历史要从轨迹表查，不要拿这个接口当"完整日志"。</p>
     *
     * @param tripId 行程 ID
     * @param runId run 标识
     * @param lastSeq 已收到的最大 seq，0 表示从头
     * @return SSE 连接
     */
    @PreAuthorize("hasAuthority('trip.read')")
    @GetMapping(value = "/{tripId}/runs/{runId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "订阅生成进度", description = "SSE；断线用 lastSeq 续传，run 结束自动关闭")
    public SseEmitter events(
            @PathVariable @NotBlank @Size(max = 64) String tripId,
            @PathVariable @NotBlank @Size(max = 64) String runId,
            @RequestParam(defaultValue = "0") long lastSeq) {
        requireRunOwner(tripId);
        return agentRunEventService.subscribe(tripId, runId, lastSeq);
    }

    /**
     * 取当前登录用户主键，未登录直接 401。
     *
     * @return 用户主键
     */
    private static long requireCurrentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user.id();
        }
        throw new BusinessException(ErrorCode.UNAUTHENTICATED);
    }

    /** 校验 tripId 归属当前用户，run 级接口统一走这里防越权。 */
    private long requireRunOwner(String tripId) {
        long userId = requireCurrentUserId();
        planningSessionService.requireOwnership(userId, tripId);
        return userId;
    }

    /** 取当前登录用户主键；异步生成允许匿名调用，所以取不到时返回 null。 */
    private static Long currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user.id();
        }
        return null;
    }

    /** 统计写入失败不能影响已经受理的生成任务。 */
    private void recordConversationStarted(Long userId) {
        try {
            statsEventRecorder.recordConversationCreated(userId);
        } catch (RuntimeException exception) {
            log.warn("会话统计埋点失败：{}", exception.getMessage());
        }
    }

    /**
     * 把本轮的规划会话准备好，并记下用户原话。
     *
     * <p>未登录时返回 0：历史是登录用户才有的能力，不该因此拦住生成本身。</p>
     *
     * @param tripId 行程 ID
     * @param threadId 前端线程号（conversationId）
     * @param query 用户输入
     * @return 会话主键，未登录或落库失败时为 0
     */
    private long rememberUserInput(String tripId, String threadId, String query) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            return 0L;
        }
        try {
            long conversationId =
                    planningSessionService.ensureConversation(user.id(), threadId, tripId, query);
            planningSessionService.recordUserMessage(conversationId, query);
            return conversationId;
        } catch (RuntimeException exc) {
            log.warn("规划会话准备失败 trip={}：{}", tripId, exc.getMessage());
            return 0L;
        }
    }

    /**
     * 记住最近一次 run，重进会话时据此取成稿。
     *
     * @param tripId 行程 ID
     * @param runId run 标识
     */
    private void rememberRun(String tripId, String runId) {
        planningSessionService.recordLatestRun(tripId, runId);
    }

    /**
     * 取客户端公网 IPv4，用于"没说出发地就按城市定位"。
     *
     * <p>只认 IPv4：高德 IP 定位对 IPv6 支持不稳。回环、内网、取不到一律返回空串，
     * 表示"不知道"，由 Python 侧退回用服务出口 IP 判断——本机开发时那就是用户自己的网络。</p>
     *
     * @param request 当前请求
     * @return 公网 IPv4，未知时为空串
     */
    private static String clientIpOf(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        String ip = forwarded != null && !forwarded.isBlank()
                ? forwarded.split(",")[0].trim()
                : request.getRemoteAddr();
        if (ip == null) {
            return "";
        }
        ip = ip.trim();
        if (ip.startsWith("::ffff:")) {
            ip = ip.substring("::ffff:".length());
        }
        if (!ip.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
            return "";
        }
        if (ip.startsWith("127.") || ip.startsWith("10.") || ip.startsWith("192.168.")
                || ip.startsWith("169.254.") || ip.startsWith("0.") || isPrivate172(ip)) {
            return "";
        }
        return ip;
    }

    /**
     * 172.16.0.0/12 是内网段，单独判断。
     *
     * @param ip IPv4 字符串
     * @return 是否落在 172.16-172.31
     */
    private static boolean isPrivate172(String ip) {
        String[] parts = ip.split("\\.");
        if (!"172".equals(parts[0])) {
            return false;
        }
        int second = Integer.parseInt(parts[1]);
        return second >= 16 && second <= 31;
    }
}
