package com.travelagent.travelplanner.profile.api;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.profile.application.UserEventService;
import com.travelagent.travelplanner.profile.application.UserPortraitService;
import com.travelagent.travelplanner.profile.domain.UserEventCommand;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户画像接口：埋点上报、画像查询与最近行为。
 *
 * <p>上报与查询都只作用于当前登录用户，权限沿用 {@code user.profile.read}，
 * 不需要额外授权点，普通用户登录后即可使用。</p>
 */
@RestController
@RequestMapping("/api/v1")
@PreAuthorize("hasAuthority('user.profile.read')")
@Tag(name = "用户画像", description = "行为埋点采集、实时兴趣特征与画像")
@Validated
public class ProfileController {

    private final UserEventService userEventService;
    private final UserPortraitService userPortraitService;

    /**
     * 创建画像接口。
     *
     * @param userEventService 埋点采集服务
     * @param userPortraitService 画像查询服务
     */
    public ProfileController(
            UserEventService userEventService,
            UserPortraitService userPortraitService) {
        this.userEventService = userEventService;
        this.userPortraitService = userPortraitService;
    }

    /**
     * 批量上报行为事件。
     *
     * @param request 事件列表
     * @param authentication 当前认证信息
     * @return 接收条数
     */
    @PostMapping("/events")
    @Operation(summary = "上报行为事件", description = "点击、点赞、收藏、分享、停留等行为，单次最多 20 条")
    public ApiResponse<EventIngestResponse> ingest(
            @Valid @RequestBody EventIngestRequest request,
            Authentication authentication) {
        long userId = currentUser(authentication).id();
        List<UserEventCommand> commands = request.events().stream()
                .map(item -> new UserEventCommand(
                        item.type(),
                        item.targetType(),
                        item.targetId(),
                        item.targetName(),
                        item.dwellMs(),
                        item.clientTime()))
                .toList();
        int accepted = userEventService.record(userId, commands);
        return ApiResponse.ok(new EventIngestResponse(accepted, LocalDateTime.now()));
    }

    /**
     * 查询当前用户画像。
     *
     * @param authentication 当前认证信息
     * @return 画像
     */
    @GetMapping("/users/me/profile")
    @Operation(summary = "查询当前用户画像", description = "兴趣标签按时间衰减后的得分排序")
    public ApiResponse<ProfileResponse> profile(Authentication authentication) {
        return ApiResponse.ok(ProfileResponse.from(
                userPortraitService.profile(currentUser(authentication).id())));
    }

    /**
     * 查询当前用户最近的行为事件。
     *
     * @param limit 条数
     * @param authentication 当前认证信息
     * @return 事件列表
     */
    @GetMapping("/users/me/events")
    @Operation(summary = "查询最近行为事件")
    public ApiResponse<List<EventView>> events(
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int limit,
            Authentication authentication) {
        return ApiResponse.ok(userEventService
                .recent(currentUser(authentication).id(), limit)
                .stream()
                .map(EventView::from)
                .toList());
    }

    private AuthenticatedUser currentUser(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new BusinessException(ErrorCode.UNAUTHENTICATED);
        }
        return user;
    }
}
