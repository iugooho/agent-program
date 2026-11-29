package com.travelagent.travelplanner.chat.api;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.chat.application.TripPlanningService;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 规划入口接口：一句话发起规划、多轮调整。
 *
 * <p>与 {@code /trips} 下行程引擎自己的查询、导出接口共存：B 只暴露入口与对话，
 * 不实现排期与导出。</p>
 */
@RestController
@RequestMapping("/api/v1/trips")
@PreAuthorize("hasAuthority('chat.use')")
@Tag(name = "实时对话", description = "旅行规划多轮对话、消息历史与流式回复")
public class TripDialogueController {

    private final TripPlanningService tripPlanningService;

    /**
     * 创建控制器。
     *
     * @param tripPlanningService 规划入口服务
     */
    public TripDialogueController(TripPlanningService tripPlanningService) {
        this.tripPlanningService = tripPlanningService;
    }

    /**
     * 一句话发起规划，返回 tripId 与第一帧进度。
     *
     * @param request 自然语言需求
     * @param authentication 当前认证信息
     * @return 受理结果
     */
    @PostMapping
    @Operation(summary = "一句话发起规划")
    public ApiResponse<TripCreatedResponse> create(
            @Valid @RequestBody TripCreateRequest request,
            Authentication authentication) {
        return ApiResponse.ok(tripPlanningService.startTrip(
                currentUser(authentication).id(), request.message()));
    }

    /**
     * 在规划会话里继续对话，用于多轮调整行程。
     *
     * @param tripId 规划请求主键
     * @param request 消息内容
     * @param authentication 当前认证信息
     * @return 用户消息与助手占位
     */
    @PostMapping("/{tripId}/messages")
    @Operation(summary = "继续对话调整行程")
    public ApiResponse<ChatExchangeResponse> sendMessage(
            @PathVariable long tripId,
            @Valid @RequestBody SendMessageRequest request,
            Authentication authentication) {
        return ApiResponse.ok(tripPlanningService.sendMessage(
                currentUser(authentication).id(), tripId, request.content()));
    }

    private AuthenticatedUser currentUser(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new BusinessException(ErrorCode.UNAUTHENTICATED);
        }
        return user;
    }
}
