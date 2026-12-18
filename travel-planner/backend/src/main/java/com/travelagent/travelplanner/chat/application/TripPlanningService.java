package com.travelagent.travelplanner.chat.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.chat.api.ChatExchangeResponse;
import com.travelagent.travelplanner.chat.api.ConversationResponse;
import com.travelagent.travelplanner.chat.api.PlanningProgressResponse;
import com.travelagent.travelplanner.chat.api.TripCreatedResponse;
import com.travelagent.travelplanner.chat.config.ChatProperties;
import com.travelagent.travelplanner.chat.domain.ConversationRepository;
import com.travelagent.travelplanner.chat.domain.PlanningProgress;
import com.travelagent.travelplanner.chat.domain.TripRequest;
import com.travelagent.travelplanner.chat.domain.TripRequestRepository;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 规划入口用例：一句话发起规划、在规划会话里继续对话、读取进度。
 *
 * <p>职责边界按分工文档：B 建会话与行程占位、维护消息与通道；需求解析交给 C，
 * 所以这里只发布 {@link TripRequestCreated} 事件，不在这里调用模型。</p>
 */
@Service
public class TripPlanningService {

    private final ConversationRepository conversationRepository;
    private final TripRequestRepository tripRequestRepository;
    private final ChatService chatService;
    private final PlanningProgressSource progressSource;
    private final ChatProperties properties;
    private final ApplicationEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;

    /**
     * 创建规划入口服务。
     *
     * @param conversationRepository 会话仓储
     * @param tripRequestRepository 规划请求仓储
     * @param chatService 对话用例
     * @param progressSource 进度数据源
     * @param properties 对话配置
     * @param eventPublisher 事件发布器
     * @param objectMapper JSON 工具
     */
    public TripPlanningService(
            ConversationRepository conversationRepository,
            TripRequestRepository tripRequestRepository,
            ChatService chatService,
            PlanningProgressSource progressSource,
            ChatProperties properties,
            ApplicationEventPublisher eventPublisher,
            ObjectMapper objectMapper) {
        this.conversationRepository = conversationRepository;
        this.tripRequestRepository = tripRequestRepository;
        this.chatService = chatService;
        this.progressSource = progressSource;
        this.properties = properties;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
    }

    /**
     * 一句话发起规划：建会话、落请求占位、发布解析事件。
     *
     * @param userId 当前用户
     * @param message 自然语言需求
     * @return tripId、会话与第一帧进度
     */
    @Transactional(rollbackFor = Exception.class)
    public TripCreatedResponse startTrip(long userId, String message) {
        String normalized = normalize(message);
        ConversationResponse conversation = chatService.createConversation(userId, titleFrom(normalized));
        TripRequest trip = tripRequestRepository.create(
                conversation.id(), requestJson(normalized));
        eventPublisher.publishEvent(new TripRequestCreated(
                trip.id(), conversation.id(), userId, normalized));
        PlanningProgress progress = progressSource.progress(trip.id())
                .orElseThrow(() -> new IllegalStateException("规划请求保存后读不到进度"));
        return new TripCreatedResponse(
                trip.id(),
                conversation.id(),
                conversation.title(),
                PlanningProgressResponse.from(progress));
    }

    /**
     * 在规划会话里继续对话，用于多轮调整行程。
     *
     * @param userId 当前用户
     * @param tripId 规划请求主键
     * @param content 用户消息
     * @return 用户消息与助手占位
     */
    @Transactional(rollbackFor = Exception.class)
    public ChatExchangeResponse sendMessage(long userId, long tripId, String content) {
        TripRequest trip = requireOwnedTrip(userId, tripId);
        return chatService.sendMessage(userId, trip.conversationId(), content);
    }

    /**
     * 查询规划进度。
     *
     * @param userId 当前用户
     * @param tripId 规划请求主键
     * @return 进度快照
     */
    public PlanningProgressResponse progress(long userId, long tripId) {
        requireOwnedTrip(userId, tripId);
        PlanningProgress progress = progressSource.progress(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TRIP_REQUEST_NOT_FOUND));
        return PlanningProgressResponse.from(progress);
    }

    private TripRequest requireOwnedTrip(long userId, long tripId) {
        TripRequest trip = tripRequestRepository.findById(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TRIP_REQUEST_NOT_FOUND));
        conversationRepository.findByIdAndUser(trip.conversationId(), userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TRIP_REQUEST_NOT_FOUND));
        return trip;
    }

    private String normalize(String message) {
        String normalized = message == null ? "" : message.strip();
        if (normalized.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "需求描述不能为空");
        }
        int maxContentChars = Math.max(1, properties.maxContentChars());
        if (normalized.length() > maxContentChars) {
            throw new BusinessException(
                    ErrorCode.PARAM_INVALID,
                    "需求描述不能超过 " + maxContentChars + " 个字符");
        }
        return normalized;
    }

    private String titleFrom(String content) {
        int maxLength = Math.max(1, properties.titleMaxLength());
        String normalized = content.replaceAll("\\s+", " ").strip();
        return normalized.length() <= maxLength
                ? normalized
                : normalized.substring(0, maxLength);
    }

    private String requestJson(String message) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("message", message);
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("规划请求 JSON 序列化失败", exception);
        }
    }
}
