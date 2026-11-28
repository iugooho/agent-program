package com.travelagent.travelplanner.tool.api;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.dto.HotelItem;
import com.travelagent.travelplanner.domain.tool.dto.HotelSearchRequest;
import com.travelagent.travelplanner.domain.tool.dto.RouteMatrix;
import com.travelagent.travelplanner.domain.tool.dto.RouteMatrixRequest;
import com.travelagent.travelplanner.domain.tool.dto.WeatherForecast;
import com.travelagent.travelplanner.domain.tool.dto.WeatherRequest;
import com.travelagent.travelplanner.tool.application.ToolInvocationContext;
import com.travelagent.travelplanner.tool.application.ToolInvocationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 住宿、天气、多点位矩阵三类工具接口。
 *
 * <p>价格类结果一律带 {@code ToolProvenance.PRICE_DISCLAIMER}，前端必须原样展示，
 * 这是需求文档"对航班、酒店和门票价格明确提示以实际预订页面为准"的落地点。</p>
 */
@RestController
@RequestMapping("/api/v1/tools")
@Tag(name = "旅行工具-住宿天气与矩阵", description = "住宿检索、天气预报、多点位距离矩阵")
public class ToolPlanningController {

    private final ToolInvocationService invocationService;
    private final AuthenticatedUserProvider userProvider;

    /**
     * 构造控制器。
     *
     * @param invocationService 工具调用服务
     * @param userProvider 当前登录用户
     */
    public ToolPlanningController(
            ToolInvocationService invocationService,
            AuthenticatedUserProvider userProvider) {
        this.invocationService = invocationService;
        this.userProvider = userProvider;
    }

    /**
     * 检索住宿。
     *
     * @param request 检索条件
     * @return 住宿列表与溯源信息
     */
    @PostMapping("/hotels/search")
    @PreAuthorize("hasAuthority('tool.hotel')")
    @Operation(summary = "检索住宿", description = "按位置、入住日期、预算与设施检索，返回推荐理由与价格提示")
    public ApiResponse<ToolResult<List<HotelItem>>> searchHotels(@RequestBody HotelSearchRequest request) {
        long userId = userProvider.require().id();
        return ApiResponse.ok(invocationService.invoke(
                ToolInvocationContext.ofUser(userId, ToolNames.SEARCH_HOTELS), request));
    }

    /**
     * 查询天气。
     *
     * @param request 查询条件
     * @return 逐日预报与溯源信息
     */
    @PostMapping("/weather")
    @PreAuthorize("hasAuthority('tool.weather')")
    @Operation(summary = "查询天气", description = "逐日预报、穿衣建议、降雨提示与恶劣天气提示")
    public ApiResponse<ToolResult<WeatherForecast>> getWeather(@RequestBody WeatherRequest request) {
        long userId = userProvider.require().id();
        return ApiResponse.ok(invocationService.invoke(
                ToolInvocationContext.ofUser(userId, ToolNames.GET_WEATHER), request));
    }

    /**
     * 计算多点位矩阵。
     *
     * @param request 矩阵请求
     * @return 距离与通行时间矩阵
     */
    @PostMapping("/routes/matrix")
    @PreAuthorize("hasAuthority('tool.route')")
    @Operation(summary = "计算多点位矩阵", description = "返回各点位两两之间的距离与通行时间，超远距离标记不可达")
    public ApiResponse<ToolResult<RouteMatrix>> getRouteMatrix(@RequestBody RouteMatrixRequest request) {
        long userId = userProvider.require().id();
        return ApiResponse.ok(invocationService.invoke(
                ToolInvocationContext.ofUser(userId, ToolNames.GET_ROUTE_MATRIX), request));
    }
}
