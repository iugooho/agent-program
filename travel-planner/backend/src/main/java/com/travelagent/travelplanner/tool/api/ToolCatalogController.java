package com.travelagent.travelplanner.tool.api;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.tool.application.ToolInvocationContext;
import com.travelagent.travelplanner.tool.application.ToolInvocationService;
import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.dto.AttractionDetail;
import com.travelagent.travelplanner.domain.tool.dto.AttractionDetailRequest;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSearchRequest;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSummary;
import com.travelagent.travelplanner.domain.tool.dto.ReservationCheckRequest;
import com.travelagent.travelplanner.domain.tool.dto.ReservationCheckResult;
import com.travelagent.travelplanner.domain.tool.dto.RestaurantSearchRequest;
import com.travelagent.travelplanner.domain.tool.dto.RestaurantItem;
import com.travelagent.travelplanner.domain.tool.dto.TransportSearchRequest;
import com.travelagent.travelplanner.domain.tool.dto.TransportOption;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 景点、交通、餐饮、预约四类工具接口。
 *
 * <p>权限点与工具名一一对应，走 {@code @PreAuthorize}，不做"登录即可用"的粗放放行：
 * 工具能力属于可授权资源，用户组与管理员组需要用同一套 RBAC 控制。</p>
 */
@RestController
@RequestMapping("/api/v1/tools")
@Tag(name = "旅行工具-景点与交通", description = "景点检索、详情、大交通、餐饮与预约校验")
public class ToolCatalogController {

    private final ToolInvocationService invocationService;
    private final AuthenticatedUserProvider userProvider;

    /**
     * 构造控制器。
     *
     * @param invocationService 工具调用服务
     * @param userProvider 当前登录用户
     */
    public ToolCatalogController(
            ToolInvocationService invocationService,
            AuthenticatedUserProvider userProvider) {
        this.invocationService = invocationService;
        this.userProvider = userProvider;
    }

    /**
     * 检索景点。
     *
     * @param request 检索条件
     * @return 景点列表与溯源信息
     */
    @PostMapping("/attractions/search")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "检索景点", description = "按城市、日期、风格与游玩时长检索景点，返回坐标与溯源信息")
    public ApiResponse<ToolResult<List<AttractionSummary>>> searchAttractions(
            @RequestBody AttractionSearchRequest request) {
        long userId = userProvider.require().id();
        return ApiResponse.ok(invocationService.invoke(
                ToolInvocationContext.ofUser(userId, ToolNames.SEARCH_ATTRACTIONS), request));
    }

    /**
     * 查询景点详情。
     *
     * @param request 详情请求
     * @return 景点详情与溯源信息
     */
    @PostMapping("/attractions/detail")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "查询景点详情", description = "返回门票、开放时间、预约要求、建议游玩时长与临时闭园提示")
    public ApiResponse<ToolResult<AttractionDetail>> getAttractionDetail(
            @RequestBody AttractionDetailRequest request) {
        long userId = userProvider.require().id();
        return ApiResponse.ok(invocationService.invoke(
                ToolInvocationContext.ofUser(userId, ToolNames.GET_ATTRACTION_DETAIL), request));
    }

    /**
     * 检索大交通。
     *
     * @param request 检索条件
     * @return 交通方案与溯源信息
     */
    @PostMapping("/transport/search")
    @PreAuthorize("hasAuthority('tool.transport')")
    @Operation(summary = "检索大交通", description = "飞机、高铁、火车，支持时间优先与价格优先排序")
    public ApiResponse<ToolResult<List<TransportOption>>> searchTransport(
            @RequestBody TransportSearchRequest request) {
        long userId = userProvider.require().id();
        return ApiResponse.ok(invocationService.invoke(
                ToolInvocationContext.ofUser(userId, ToolNames.SEARCH_TRANSPORT), request));
    }

    /**
     * 检索餐饮。
     *
     * @param request 检索条件
     * @return 餐饮列表与溯源信息
     */
    @PostMapping("/restaurants/search")
    @PreAuthorize("hasAuthority('tool.restaurant')")
    @Operation(summary = "检索餐饮", description = "按位置、口味、预算与忌口检索，支持按行程点位顺路过滤")
    public ApiResponse<ToolResult<List<RestaurantItem>>> searchRestaurants(
            @RequestBody RestaurantSearchRequest request) {
        long userId = userProvider.require().id();
        return ApiResponse.ok(invocationService.invoke(
                ToolInvocationContext.ofUser(userId, ToolNames.SEARCH_RESTAURANTS), request));
    }

    /**
     * 校验景点预约要求。
     *
     * @param request 校验请求
     * @return 预约校验结果与溯源信息
     */
    @PostMapping("/reservations/check")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "校验预约要求", description = "按景点、日期与人数判断是否需要预约及可预约渠道")
    public ApiResponse<ToolResult<ReservationCheckResult>> checkReservation(
            @RequestBody ReservationCheckRequest request) {
        long userId = userProvider.require().id();
        return ApiResponse.ok(invocationService.invoke(
                ToolInvocationContext.ofUser(userId, ToolNames.CHECK_RESERVATION), request));
    }

    /**
     * 列出全部已注册工具名。
     *
     * @return 工具名列表
     */
    @GetMapping("/names")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "列出工具名", description = "供前端与智能体确认当前可调用的工具清单")
    public ApiResponse<List<String>> listToolNames() {
        userProvider.require();
        return ApiResponse.ok(invocationService.listToolNames());
    }
}
