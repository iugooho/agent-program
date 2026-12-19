package com.travelagent.travelplanner.agent.application;

import com.travelagent.travelplanner.agent.infrastructure.persistence.PlanningSessionInsert;
import com.travelagent.travelplanner.agent.infrastructure.persistence.PlanningSessionMapper;
import com.travelagent.travelplanner.agent.infrastructure.persistence.PlanningSessionMapper.PlanningSessionRow;
import com.travelagent.travelplanner.chat.domain.ChatMessage;
import com.travelagent.travelplanner.chat.domain.ChatMessageRepository;
import com.travelagent.travelplanner.chat.domain.MessageRole;
import com.travelagent.travelplanner.chat.domain.MessageStatus;
import com.travelagent.travelplanner.chat.domain.MessageType;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.rbac.application.AuditTrail;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 规划会话：把"行程生成"的每一轮对话落到 {@code conversations / messages}，
 * 让规划页能像聊天页那样左侧列会话、点开即恢复。
 *
 * <p>为什么单独一层：{@code POST /trips/{tripId}/generate} 原来只把 conversationId 当
 * LangGraph 的 thread_id 用，一个字都不入库，所以规划页永远只有"当前这一屏"。这里把
 * 用户输入、助手成稿、最近一次 run 三件事补上，历史才有东西可恢复。</p>
 *
 * <p>写库失败不影响生成：对话记录是体验增强，不该把已经跑起来的 run 拖崩。</p>
 */
@Service
public class PlanningSessionService {

    private static final Logger log = LoggerFactory.getLogger(PlanningSessionService.class);

    /** 会话标题最大长度，与 conversations.title 列宽对齐留余量。 */
    private static final int TITLE_MAX = 40;

    private final PlanningSessionMapper mapper;

    private final ChatMessageRepository messageRepository;

    private final AuditTrail auditTrail;

    /**
     * 构造服务。
     *
     * @param mapper 规划会话 Mapper
     * @param messageRepository 消息仓储
     * @param auditTrail 业务操作审计
     */
    public PlanningSessionService(
            PlanningSessionMapper mapper,
            ChatMessageRepository messageRepository,
            AuditTrail auditTrail) {
        this.mapper = mapper;
        this.messageRepository = messageRepository;
        this.auditTrail = auditTrail;
    }

    /**
     * 取或建一个规划会话，并把它指向本次这一轮的行程。
     *
     * <p>一次对话只有一个线程号（前端 conversationId），但每轮 generate 都会换 tripId，
     * 所以命中已有会话时要顺手 rebind，否则重进会话会取到上一轮的成稿。</p>
     *
     * @param userId 用户主键
     * @param threadId 线程号（前端 conversationId），为空时退回按 tripId 找
     * @param tripId 行程标识
     * @param firstMessage 首条消息，用来起标题
     * @return 会话主键
     */
    @Transactional(rollbackFor = Exception.class)
    public long ensureConversation(long userId, String threadId, String tripId, String firstMessage) {
        String thread = threadId == null ? "" : threadId.strip();
        PlanningSessionRow existing = thread.isEmpty()
                ? mapper.findByTrip(userId, tripId)
                : mapper.findByThread(userId, thread);
        if (existing != null) {
            mapper.bindTrip(existing.id(), tripId);
            return existing.id();
        }
        PlanningSessionInsert insert =
                new PlanningSessionInsert(userId, titleOf(firstMessage), thread.isEmpty() ? tripId : thread, tripId);
        mapper.insertPlanning(insert);
        return insert.getId() == null ? 0L : insert.getId();
    }

    /**
     * 记一条用户输入。
     *
     * @param conversationId 会话主键
     * @param text 用户原话
     */
    public void recordUserMessage(long conversationId, String text) {
        if (conversationId <= 0 || text == null || text.isBlank()) {
            return;
        }
        try {
            messageRepository.create(
                    conversationId,
                    MessageRole.USER,
                    MessageType.TEXT,
                    text.strip(),
                    MessageStatus.COMPLETED,
                    null,
                    null);
            mapper.touch(conversationId);
        } catch (RuntimeException exc) {
            log.warn("规划对话落库失败 conversation={}：{}", conversationId, exc.getMessage());
        }
    }

    /**
     * 记一条助手回复（成稿摘要、追问、失败原因都走这里）。
     *
     * @param conversationId 会话主键
     * @param text 内容
     * @param failed 是否失败
     */
    public void recordAssistantMessage(long conversationId, String text, boolean failed) {
        if (conversationId <= 0) {
            return;
        }
        String content = text == null ? "" : text.strip();
        if (content.isEmpty()) {
            content = failed ? "本次规划没有产出内容，请换个说法重试。" : "已完成。";
        }
        try {
            messageRepository.create(
                    conversationId,
                    MessageRole.ASSISTANT,
                    MessageType.STREAM,
                    content,
                    failed ? MessageStatus.FAILED : MessageStatus.COMPLETED,
                    null,
                    failed ? content : null);
            mapper.touch(conversationId);
        } catch (RuntimeException exc) {
            log.warn("规划回复落库失败 conversation={}：{}", conversationId, exc.getMessage());
        }
    }

    /**
     * 按行程回写助手消息，给事件流收尾用（那里没有当前用户）。
     *
     * @param tripId 行程标识
     * @param text 内容
     * @param failed 是否失败
     */
    public void recordAssistantForTrip(String tripId, String text, boolean failed) {
        if (tripId == null || tripId.isBlank()) {
            return;
        }
        Long conversationId = mapper.findConversationIdByTrip(tripId);
        if (conversationId == null) {
            return;
        }
        recordAssistantMessage(conversationId, text, failed);
    }

    /**
     * 记录最近一次 run，供重进会话时取成稿。
     *
     * @param tripId 行程标识
     * @param runId run 标识
     */
    public void recordLatestRun(String tripId, String runId) {
        if (tripId == null || tripId.isBlank() || runId == null || runId.isBlank()) {
            return;
        }
        try {
            mapper.updateLatestRunByTrip(tripId, runId);
        } catch (RuntimeException exc) {
            log.warn("记录最近 run 失败 trip={}：{}", tripId, exc.getMessage());
        }
    }

    /**
     * 列出用户的规划会话。
     *
     * @param userId 用户主键
     * @param limit 每页条数
     * @param offset 偏移量
     * @return 会话摘要
     */
    public List<Summary> list(long userId, int limit, int offset) {
        List<PlanningSessionRow> rows = mapper.listByUser(userId, limit, offset);
        List<Summary> result = new ArrayList<>(rows.size());
        for (PlanningSessionRow row : rows) {
            result.add(new Summary(
                    row.id(),
                    row.threadId(),
                    row.tripId(),
                    row.title(),
                    row.latestRunId(),
                    row.messageCount() == null ? 0 : row.messageCount(),
                    preview(row.lastMessagePreview()),
                    row.lastMessageTime()));
        }
        return result;
    }

    /**
     * 取一个规划会话的历史。
     *
     * @param userId 用户主键
     * @param tripId 行程标识
     * @return 历史，会话不存在时为空历史
     */
    public History history(long userId, String tripId) {
        PlanningSessionRow row = mapper.findByTrip(userId, tripId);
        if (row == null) {
            return new History(0L, tripId, null, Collections.emptyList());
        }
        List<ChatMessage> messages = messageRepository.findRecent(row.id(), null, 200);
        List<HistoryMessage> result = new ArrayList<>(messages.size());
        for (ChatMessage message : messages) {
            result.add(new HistoryMessage(
                    message.id(),
                    message.role().name(),
                    message.content(),
                    message.status().name(),
                    message.createTime()));
        }
        // findRecent 返回的是按时间正序的最近 N 条（聊天模块同样按正序消费），直接按序展示
        return new History(row.id(), tripId, row.latestRunId(), result);
    }

    /**
     * 校验 tripId 归属当前用户，用于 run 级接口的横向越权防护。
     *
     * <p>run 由某个 tripId 创建，而 tripId 通过 planning_session 归属用户；
     * 对 run 的补参、取消、状态、成稿、知识命中、改稿与事件流操作都先做这一步。</p>
     *
     * @param userId 当前用户主键
     * @param tripId 行程标识
     */
    public void requireOwnership(long userId, String tripId) {
        if (mapper.findByTrip(userId, tripId) == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
    }

    /**
     * 删除一个规划会话。
     *
     * @param userId 用户主键
     * @param tripId 行程标识
     * @return 是否真的删了
     */
    public boolean delete(long userId, String tripId) {
        PlanningSessionRow row = mapper.findByTrip(userId, tripId);
        if (row == null) {
            return false;
        }
        boolean deleted = mapper.softDelete(row.id(), userId) > 0;
        if (deleted) {
            Map<String, Object> before = new LinkedHashMap<>();
            before.put("title", row.title());
            before.put("tripId", tripId);
            auditTrail.record("PLANNING_SESSION", row.id(), "PLANNING_SESSION_DELETE", before, null);
        }
        return deleted;
    }

    private String titleOf(String firstMessage) {
        String normalized = firstMessage == null ? "" : firstMessage.replaceAll("\\s+", " ").strip();
        if (normalized.isEmpty()) {
            return "新的行程规划";
        }
        return normalized.length() <= TITLE_MAX ? normalized : normalized.substring(0, TITLE_MAX) + "…";
    }

    private String preview(String content) {
        if (content == null || content.isBlank()) {
            return "";
        }
        String normalized = content.replaceAll("\\s+", " ").strip();
        return normalized.length() <= 60 ? normalized : normalized.substring(0, 60) + "…";
    }

    /**
     * 会话摘要。
     *
     * @param conversationId 会话主键
     * @param threadId 线程号（前端 conversationId）
     * @param tripId 行程标识
     * @param title 标题
     * @param latestRunId 最近一次 run
     * @param messageCount 消息条数
     * @param lastMessagePreview 最近消息预览
     * @param lastMessageTime 最近消息时间
     */
    public record Summary(
            long conversationId,
            String threadId,
            String tripId,
            String title,
            String latestRunId,
            int messageCount,
            String lastMessagePreview,
            java.time.LocalDateTime lastMessageTime) {
    }

    /**
     * 会话历史。
     *
     * @param conversationId 会话主键，0 表示还没有会话
     * @param tripId 行程标识
     * @param latestRunId 最近一次 run
     * @param messages 消息，按时间正序
     */
    public record History(
            long conversationId,
            String tripId,
            String latestRunId,
            List<HistoryMessage> messages) {
    }

    /**
     * 历史消息。
     *
     * @param id 消息主键
     * @param role 角色
     * @param content 内容
     * @param status 状态
     * @param createTime 创建时间
     */
    public record HistoryMessage(
            long id,
            String role,
            String content,
            String status,
            java.time.LocalDateTime createTime) {
    }
}
