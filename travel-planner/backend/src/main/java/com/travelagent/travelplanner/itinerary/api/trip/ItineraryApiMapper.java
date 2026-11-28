package com.travelagent.travelplanner.itinerary.api.trip;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.itinerary.domain.plan.BudgetBreakdown;
import com.travelagent.travelplanner.itinerary.domain.plan.HotelPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryPatch;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryPatchOperation;
import com.travelagent.travelplanner.itinerary.domain.plan.ItinerarySummary;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryVersionSummary;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFile;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryWarning;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTask;
import com.travelagent.travelplanner.itinerary.domain.plan.SavedItinerary;
import com.travelagent.travelplanner.itinerary.domain.plan.ToolEvidenceRef;
import com.travelagent.travelplanner.itinerary.domain.plan.TransportPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 行程领域对象与接口 DTO 之间的转换。
 *
 * <p>时间统一转成 ISO 字符串，避免前端再做时区推断；集合字段一律给出空列表而不是 null。</p>
 */
public final class ItineraryApiMapper {

    private ItineraryApiMapper() {
    }

    /**
     * 映射列表项。
     *
     * @param summary 领域摘要
     * @return 响应
     */
    public static ItinerarySummaryResponse toSummary(ItinerarySummary summary) {
        return new ItinerarySummaryResponse(
                summary.id(),
                summary.title(),
                summary.destinations(),
                summary.startDate(),
                summary.totalDays(),
                summary.totalCost(),
                summary.status().name(),
                summary.version(),
                summary.shareToken(),
                text(summary.updateTime()));
    }

    /**
     * 映射列表页。
     *
     * @param rows 领域摘要
     * @param nextCursor 下一页游标
     * @param hasMore 是否还有更多
     * @return 响应
     */
    public static ItineraryPageResponse toPage(List<ItinerarySummary> rows, Long nextCursor, boolean hasMore) {
        List<ItinerarySummaryResponse> items = new ArrayList<>();
        for (ItinerarySummary row : rows) {
            items.add(toSummary(row));
        }
        return new ItineraryPageResponse(items, nextCursor, hasMore);
    }

    /**
     * 映射详情。
     *
     * @param saved 行程快照
     * @return 响应
     */
    public static ItineraryDetailResponse toDetail(SavedItinerary saved) {
        TripItinerary itinerary = saved.itinerary();
        List<DayPlanResponse> days = new ArrayList<>();
        for (TripDayPlan day : itinerary.days()) {
            days.add(toDay(day));
        }
        List<WarningResponse> warnings = new ArrayList<>();
        for (ItineraryWarning warning : itinerary.warnings()) {
            warnings.add(new WarningResponse(
                    warning.code(), warning.level().name(), warning.dayNo(), warning.message()));
        }
        List<EvidenceRefResponse> evidences = new ArrayList<>();
        for (ToolEvidenceRef evidence : itinerary.evidences()) {
            evidences.add(new EvidenceRefResponse(
                    evidence.source(), evidence.description(), text(evidence.fetchedAt())));
        }
        return new ItineraryDetailResponse(
                saved.id(),
                saved.version(),
                saved.status().name(),
                saved.title(),
                saved.totalCost(),
                saved.shareToken(),
                itinerary.startDate(),
                itinerary.totalDays(),
                itinerary.travelers(),
                itinerary.destinations(),
                toBudget(itinerary.budget()),
                days,
                warnings,
                evidences,
                text(saved.updateTime()));
    }

    /**
     * 映射版本列表。
     *
     * @param rows 版本摘要
     * @return 响应
     */
    public static List<ItineraryVersionResponse> toVersions(List<ItineraryVersionSummary> rows) {
        List<ItineraryVersionResponse> responses = new ArrayList<>();
        for (ItineraryVersionSummary row : rows) {
            responses.add(new ItineraryVersionResponse(
                    row.version(), row.status().name(), row.current(), row.totalCost(),
                    row.title(), row.editor(), text(row.createTime())));
        }
        return responses;
    }

    /**
     * 把接口层的编辑请求转成领域指令。
     *
     * @param requests 请求操作
     * @return 领域操作
     */
    public static List<ItineraryPatch> toPatches(List<PatchOperationRequest> requests) {
        List<ItineraryPatch> patches = new ArrayList<>();
        if (requests == null) {
            return patches;
        }
        for (PatchOperationRequest request : requests) {
            patches.add(new ItineraryPatch(
                    parseOperation(request.operation()),
                    request.dayNo(),
                    request.itemId(),
                    request.target(),
                    request.targetPosition(),
                    request.payload() == null ? java.util.Map.of() : request.payload()));
        }
        return patches;
    }

    private static ItineraryPatchOperation parseOperation(String text) {
        if (text == null || text.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "编辑操作类型不能为空");
        }
        try {
            return ItineraryPatchOperation.valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "不支持的编辑操作: " + text);
        }
    }

    /**
     * 转换导出文件为接口响应。
     *
     * @param file 导出记录
     * @param now 当前时间，用于判断下载地址是否仍有效
     * @return 文件响应
     */
    public static ExportFileResponse toFile(ExportFile file, LocalDateTime now) {
        if (file == null) {
            return null;
        }
        String downloadUrl = null;
        if (file.downloadable(now) && file.downloadToken() != null) {
            downloadUrl = "/api/v1/export-files/" + file.id() + "/content?token=" + file.downloadToken();
        }
        return new ExportFileResponse(
                file.id(),
                file.type() == null ? null : file.type().name(),
                file.status() == null ? null : file.status().name(),
                file.fileName(),
                file.contentType(),
                file.sizeBytes(),
                file.storagePath(),
                downloadUrl,
                text(file.expiresAt()),
                file.errorMessage());
    }

    /**
     * 转换规划任务为导出任务响应。
     *
     * @param task 规划任务
     * @param file 关联导出文件，可为空
     * @param now 当前时间
     * @return 导出任务响应
     */
    public static ExportTaskResponse toTask(PlanningTask task, ExportFile file, LocalDateTime now) {
        return new ExportTaskResponse(
                task.taskId(),
                task.itineraryId(),
                task.type() == null ? null : task.type().name(),
                task.status() == null ? null : task.status().name(),
                task.step(),
                task.progress(),
                task.message(),
                task.failureReason(),
                toFile(file, now));
    }

    private static DayPlanResponse toDay(TripDayPlan day) {
        List<ItineraryItemResponse> items = new ArrayList<>();
        for (ItineraryItem item : day.items()) {
            items.add(new ItineraryItemResponse(
                    item.id(),
                    item.seq(),
                    item.type() == null ? null : item.type().name(),
                    item.title(),
                    item.startTime(),
                    item.endTime(),
                    item.location(),
                    item.cost(),
                    item.fixed(),
                    item.notes()));
        }
        return new DayPlanResponse(
                day.dayNo(),
                day.date(),
                day.city(),
                day.intensity() == null ? null : day.intensity().name(),
                toHotel(day.hotel()),
                toTransport(day.transport()),
                items,
                day.dayTips());
    }

    private static HotelResponse toHotel(HotelPlan hotel) {
        if (hotel == null) {
            return null;
        }
        return new HotelResponse(
                hotel.name(),
                hotel.address(),
                hotel.nightlyCost(),
                text(hotel.checkInDate()),
                text(hotel.checkOutDate()),
                hotel.notes());
    }

    private static TransportResponse toTransport(TransportPlan transport) {
        if (transport == null) {
            return null;
        }
        return new TransportResponse(
                transport.mode(),
                transport.fromCity(),
                transport.toCity(),
                transport.departTime(),
                transport.arriveTime(),
                transport.durationMinutes(),
                transport.cost(),
                transport.notes());
    }

    private static BudgetResponse toBudget(BudgetBreakdown budget) {
        if (budget == null) {
            return null;
        }
        return new BudgetResponse(
                budget.transport(),
                budget.accommodation(),
                budget.tickets(),
                budget.meals(),
                budget.others(),
                budget.total(),
                budget.perPerson(),
                budget.budgetLimit(),
                budget.overBudget(),
                budget.suggestions() == null ? List.of() : budget.suggestions());
    }

    private static List<String> splitDestinations(String destinations) {
        if (destinations == null || destinations.isBlank()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String item : destinations.split(",")) {
            if (!item.isBlank()) {
                result.add(item.trim());
            }
        }
        return result;
    }

    private static String text(String value) {
        return value;
    }

    private static String text(LocalDate value) {
        return value == null ? null : value.toString();
    }

    private static String text(LocalDateTime value) {
        return value == null ? null : value.toString();
    }
}
