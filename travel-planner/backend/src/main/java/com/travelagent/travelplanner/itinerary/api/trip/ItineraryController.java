package com.travelagent.travelplanner.itinerary.api.trip;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.itinerary.application.engine.ItineraryApplicationService;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFile;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFileType;
import com.travelagent.travelplanner.itinerary.domain.plan.SavedItinerary;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 行程引擎接口：列表、详情、删除、编辑、增量重算、版本、分享与四类导出。
 *
 * <p>资源路径使用 {@code /api/v1/itineraries}：既有 {@code /api/v1/trips} 已被历史 travel_plan
 * 控制器占用，若要与分工方案原文统一路径，需要先迁移旧接口后再改本类的基础路径。</p>
 */
@RestController
@RequestMapping("/api/v1/itineraries")
@Tag(name = "行程引擎")
public class ItineraryController {

    private final ItineraryApplicationService itineraryService;
    private final AuthenticatedUserProvider currentUserProvider;

    /**
     * 创建控制器。
     *
     * @param itineraryService 行程应用服务
     * @param currentUserProvider 当前用户提供者
     */
    public ItineraryController(
            ItineraryApplicationService itineraryService,
            AuthenticatedUserProvider currentUserProvider) {
        this.itineraryService = itineraryService;
        this.currentUserProvider = currentUserProvider;
    }

    /**
     * 我的行程列表，keyset 分页并支持关键词搜索。
     *
     * @param keyword 关键词
     * @param cursor 游标
     * @param size 页大小
     * @return 分页结果
     */
    @GetMapping
    @PreAuthorize("hasAuthority('trip.read')")
    @Operation(summary = "我的行程列表")
    public ApiResponse<ItineraryPageResponse> list(
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "cursor", required = false) Long cursor,
            @RequestParam(name = "size", required = false) Integer size) {
        long userId = currentUserProvider.require().id();
        ItineraryApplicationService.ItineraryPage page = itineraryService.list(userId, keyword, cursor, size);
        return ApiResponse.ok(ItineraryApiMapper.toPage(page.items(), page.nextCursor(), page.hasMore()));
    }

    /**
     * 行程详情。
     *
     * @param itineraryId 行程主键
     * @return 详情
     */
    @GetMapping("/{itineraryId}")
    @PreAuthorize("hasAuthority('trip.read')")
    @Operation(summary = "行程详情")
    public ApiResponse<ItineraryDetailResponse> detail(@PathVariable long itineraryId) {
        long userId = currentUserProvider.require().id();
        return ApiResponse.ok(ItineraryApiMapper.toDetail(itineraryService.detail(userId, itineraryId)));
    }

    /**
     * 把一次已有的规划采纳为行程。
     *
     * <p>供"生成 -> 管理"衔接使用：同一份规划重复采纳时返回已有行程。</p>
     *
     * @param planId 旧规划主键
     * @return 行程详情
     */
    @PostMapping("/adopt/{planId}")
    @PreAuthorize("hasAuthority('trip.create')")
    @Operation(summary = "采纳已有规划为行程")
    public ApiResponse<ItineraryDetailResponse> adopt(@PathVariable long planId) {
        long userId = currentUserProvider.require().id();
        return ApiResponse.ok(ItineraryApiMapper.toDetail(itineraryService.adopt(userId, planId)));
    }

    /**
     * 删除行程。
     *
     * @param itineraryId 行程主键
     * @return 空响应
     */
    @DeleteMapping("/{itineraryId}")
    @PreAuthorize("hasAuthority('trip.delete')")
    @Operation(summary = "删除行程")
    public ApiResponse<Void> delete(@PathVariable long itineraryId) {
        long userId = currentUserProvider.require().id();
        itineraryService.delete(userId, itineraryId);
        return ApiResponse.ok(null);
    }

    /**
     * 手动编辑明细，版本递增。
     *
     * @param itineraryId 行程主键
     * @param request 编辑请求
     * @return 新版本详情
     */
    @PatchMapping("/{itineraryId}/itinerary")
    @PreAuthorize("hasAuthority('trip.create')")
    @Operation(summary = "手动编辑行程明细")
    public ApiResponse<ItineraryDetailResponse> patch(
            @PathVariable long itineraryId,
            @Valid @RequestBody ItineraryPatchRequest request) {
        long userId = currentUserProvider.require().id();
        SavedItinerary updated = itineraryService.patch(
                userId,
                itineraryId,
                request.expectedVersion(),
                ItineraryApiMapper.toPatches(request.operations()));
        return ApiResponse.ok(ItineraryApiMapper.toDetail(updated));
    }

    /**
     * 增量重算，只重排受影响日期。
     *
     * @param itineraryId 行程主键
     * @param request 重算请求
     * @return 新版本详情
     */
    @PostMapping("/{itineraryId}/optimize")
    @PreAuthorize("hasAuthority('trip.create')")
    @Operation(summary = "增量重算行程")
    public ApiResponse<ItineraryDetailResponse> optimize(
            @PathVariable long itineraryId,
            @RequestBody OptimizeRequest request) {
        long userId = currentUserProvider.require().id();
        SavedItinerary updated = itineraryService.optimize(
                userId,
                itineraryId,
                request.expectedVersion(),
                ItineraryApiMapper.toPatches(request.operations()));
        return ApiResponse.ok(ItineraryApiMapper.toDetail(updated));
    }

    /**
     * 历史版本列表。
     *
     * @param itineraryId 行程主键
     * @return 版本列表
     */
    @GetMapping("/{itineraryId}/versions")
    @PreAuthorize("hasAuthority('trip.read')")
    @Operation(summary = "行程历史版本")
    public ApiResponse<List<ItineraryVersionResponse>> versions(@PathVariable long itineraryId) {
        long userId = currentUserProvider.require().id();
        return ApiResponse.ok(ItineraryApiMapper.toVersions(itineraryService.versions(userId, itineraryId)));
    }

    /**
     * 生成分享链接。
     *
     * @param itineraryId 行程主键
     * @return 分享令牌与地址
     */
    @PostMapping("/{itineraryId}/share")
    @PreAuthorize("hasAuthority('trip.read')")
    @Operation(summary = "生成行程分享链接")
    public ApiResponse<ShareResponse> share(@PathVariable long itineraryId) {
        long userId = currentUserProvider.require().id();
        String token = itineraryService.share(userId, itineraryId);
        return ApiResponse.ok(new ShareResponse(token, "/share/" + token));
    }

    /**
     * 导出 Word。
     *
     * @param itineraryId 行程主键
     * @return 任务信息
     */
    @PostMapping("/{itineraryId}/export/word")
    @PreAuthorize("hasAuthority('trip.read')")
    @Operation(summary = "导出行程 Word")
    public ApiResponse<ExportSubmitResponse> exportWord(@PathVariable long itineraryId) {
        return submit(itineraryId, ExportFileType.WORD);
    }

    /**
     * 导出 PDF。
     *
     * @param itineraryId 行程主键
     * @return 任务信息
     */
    @PostMapping("/{itineraryId}/export/pdf")
    @PreAuthorize("hasAuthority('trip.read')")
    @Operation(summary = "导出行程 PDF")
    public ApiResponse<ExportSubmitResponse> exportPdf(@PathVariable long itineraryId) {
        return submit(itineraryId, ExportFileType.PDF);
    }

    /**
     * 导出长图。
     *
     * @param itineraryId 行程主键
     * @return 任务信息
     */
    @PostMapping("/{itineraryId}/export/image")
    @PreAuthorize("hasAuthority('trip.read')")
    @Operation(summary = "导出行程长图")
    public ApiResponse<ExportSubmitResponse> exportImage(@PathVariable long itineraryId) {
        return submit(itineraryId, ExportFileType.IMAGE);
    }

    /**
     * 导出微信长文。
     *
     * @param itineraryId 行程主键
     * @return 任务信息
     */
    @PostMapping("/{itineraryId}/export/longtext")
    @PreAuthorize("hasAuthority('trip.read')")
    @Operation(summary = "导出行程微信长文")
    public ApiResponse<ExportSubmitResponse> exportLongText(@PathVariable long itineraryId) {
        return submit(itineraryId, ExportFileType.LONGTEXT);
    }

    private ApiResponse<ExportSubmitResponse> submit(long itineraryId, ExportFileType type) {
        long userId = currentUserProvider.require().id();
        ExportFile file = itineraryService.requestExport(userId, itineraryId, type);
        return ApiResponse.ok(new ExportSubmitResponse(
                file.taskId(), file.id(), file.status().name(), 10));
    }
}
