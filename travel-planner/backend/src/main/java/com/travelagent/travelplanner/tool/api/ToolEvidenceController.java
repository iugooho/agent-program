package com.travelagent.travelplanner.tool.api;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.itinerary.application.TravelPlanService;
import com.travelagent.travelplanner.tool.api.dto.EvidenceItemResponse;
import com.travelagent.travelplanner.tool.api.dto.PageResponse;
import com.travelagent.travelplanner.tool.api.dto.ToolCallItemResponse;
import com.travelagent.travelplanner.tool.api.dto.ToolCallEvidenceResponse;
import com.travelagent.travelplanner.tool.api.dto.TripSourceResponse;
import com.travelagent.travelplanner.tool.application.ToolInvocationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 数据溯源与工具调用记录查询接口。
 *
 * <p>两个接口都做归属校验：调用记录按当前登录用户过滤，行程证据先走
 * {@link TravelPlanService#requireVisible(long, long)}，越权一律报"不存在"而不是"无权限"，
 * 避免通过状态码探测他人行程是否存在。</p>
 *
 * <p>响应类型都写成具体 record 而不是 {@code Map<String, Object>}：
 * Map 会让 OpenAPI 退化成 {@code Record<string, unknown>}，前端拿不到字段提示。</p>
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "旅行工具-溯源与审计", description = "行程数据来源证据、工具调用记录查询")
public class ToolEvidenceController {

    private static final String REF_TYPE_TOOL_CALL = "tool_call";
    private static final String REF_TYPE_TRAVEL_PLAN = "travel_plan";

    private final ToolInvocationService invocationService;
    private final TravelPlanService travelPlanService;
    private final AuthenticatedUserProvider userProvider;

    /**
     * 构造控制器。
     *
     * @param invocationService 工具调用服务
     * @param travelPlanService 行程服务，用于归属校验
     * @param userProvider 当前登录用户
     */
    public ToolEvidenceController(
            ToolInvocationService invocationService,
            TravelPlanService travelPlanService,
            AuthenticatedUserProvider userProvider) {
        this.invocationService = invocationService;
        this.travelPlanService = travelPlanService;
        this.userProvider = userProvider;
    }

    /**
     * 查询某个旅行计划的实时数据来源证据。
     *
     * @param tripId 旅行计划主键
     * @return 证据列表
     */
    @GetMapping("/trips/{tripId}/sources")
    @PreAuthorize("hasAuthority('tool.evidence')")
    @Operation(summary = "查询行程数据来源", description = "返回该行程引用的实时数据来源、查询时间与有效期")
    public ApiResponse<TripSourceResponse> listTripSources(@PathVariable long tripId) {
        long userId = userProvider.require().id();
        travelPlanService.requireVisible(userId, tripId);
        List<EvidenceItemResponse> items = invocationService.findEvidenceItems(REF_TYPE_TRAVEL_PLAN, tripId);
        return ApiResponse.ok(new TripSourceResponse(tripId, items, items.size()));
    }

    /**
     * 查询当前用户的工具调用记录。
     *
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果
     */
    @GetMapping("/tools/calls")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "查询工具调用记录", description = "按当前登录用户分页返回工具名、参数、状态与耗时")
    public ApiResponse<PageResponse<ToolCallItemResponse>> listToolCalls(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        long userId = userProvider.require().id();
        return ApiResponse.ok(invocationService.listCalls(userId, page, size));
    }

    /**
     * 查询某次工具调用的溯源证据。
     *
     * @param toolCallId 工具调用主键
     * @return 证据列表
     */
    @GetMapping("/tools/calls/{toolCallId}/evidence")
    @PreAuthorize("hasAuthority('tool.attraction')")
    @Operation(summary = "查询单次调用的证据", description = "返回该次工具调用写入的来源证据与有效期")
    public ApiResponse<ToolCallEvidenceResponse> listCallEvidence(@PathVariable long toolCallId) {
        long userId = userProvider.require().id();
        if (!invocationService.ownedByUser(userId, toolCallId)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "工具调用记录不存在");
        }
        List<EvidenceItemResponse> items = invocationService.findEvidenceItems(REF_TYPE_TOOL_CALL, toolCallId);
        return ApiResponse.ok(new ToolCallEvidenceResponse(toolCallId, items, items.size()));
    }

    /**
     * 查询全量工具调用记录，仅管理员可见，用于审计。
     *
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果
     */
    @GetMapping("/admin/tools/calls")
    @PreAuthorize("hasAuthority('tool.audit')")
    @Operation(summary = "审计全部工具调用", description = "管理员查看全部用户的工具调用记录")
    public ApiResponse<PageResponse<ToolCallItemResponse>> listAllToolCalls(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        userProvider.require();
        return ApiResponse.ok(invocationService.listAllCalls(page, size));
    }
}
