package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.ToolDegradeReason;
import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.TravelTool;
import com.travelagent.travelplanner.domain.tool.dto.ReservationCheckRequest;
import com.travelagent.travelplanner.domain.tool.dto.ReservationCheckResult;
import com.travelagent.travelplanner.domain.tool.mock.MockCatalog;
import com.travelagent.travelplanner.tool.application.ToolCacheTtl;
import com.travelagent.travelplanner.tool.application.ToolResultCache;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 预约条件校验工具。
 *
 * <p>对应《需求文档》FR-3.2 的预约与闭园校验，以及《技术方案》工具 {@code check_reservation}。
 * 判断素材是景点自身的规则加出行日期：周一闭馆、需实名预约、旺季限流、证件要求。
 * 结果只陈述条件是否满足，不给替代方案，替代景点由行程引擎决定。</p>
 */
@Component
public class CheckReservationTool implements TravelTool<ReservationCheckRequest, ReservationCheckResult> {

    private final ToolResultCache cache;

    /**
     * 构造工具。
     *
     * @param cache 工具结果缓存
     */
    public CheckReservationTool(ToolResultCache cache) {
        this.cache = cache;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String name() {
        return ToolNames.CHECK_RESERVATION;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ToolResult<ReservationCheckResult> execute(ReservationCheckRequest request) {
        String key = name() + ":" + request.attractionId() + ":" + request.visitDate()
                + ":" + request.visitorCount() + ":" + request.hasIdCard();
        var cached = cache.get(key);
        if (cached.isPresent()) {
            @SuppressWarnings("unchecked")
            ToolResult<ReservationCheckResult> hit =
                    (ToolResult<ReservationCheckResult>) cached.get().value();
            return hit;
        }
        ReservationCheckResult result = MockCatalog.attraction(
                        request.attractionId() == null ? -1L : request.attractionId())
                .map(summary -> evaluate(summary.name(), summary.openInfo(), request))
                .orElseGet(() -> new ReservationCheckResult(
                        request.attractionId(), "未知景点", request.visitDate(),
                        false, false, null,
                        List.of("景点编号不存在，无法校验预约条件"), List.of()));
        ToolProvenance provenance = ToolProvenance.degraded(
                MockCatalog.SOURCE_NAME, ToolDegradeReason.NOT_CONFIGURED, Instant.now());
        ToolResult<ReservationCheckResult> toolResult = ToolResult.degraded(
                result, provenance, List.of("预约规则来自演示数据集，请以官方公告为准"));
        cache.put(key, toolResult, ToolCacheTtl.RESERVATION);
        return toolResult;
    }

    private ReservationCheckResult evaluate(
            String name, String openInfo, ReservationCheckRequest request) {
        List<String> reasons = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        boolean closedOnMonday = openInfo.contains("周一闭馆");
        boolean monday = request.visitDate() != null && request.visitDate().getDayOfWeek().getValue() == 1;
        if (closedOnMonday && monday) {
            reasons.add("该景点周一闭馆，到访日期不可行");
        }
        boolean needsReservation = name.contains("故宫") || name.contains("兵马俑")
                || name.contains("博物馆");
        // 日期只影响「能不能去」：已过日期不可行，当天要提醒确认余量，未来日期正常可游。
        // 之前把「不晚于今天」一律判成不可行，导致当天到访被误判，测试也会随日期漂移。
        if (needsReservation && request.visitDate() != null) {
            LocalDate today = LocalDate.now();
            if (request.visitDate().isBefore(today)) {
                reasons.add("到访日期已过，无法预约");
            } else if (request.visitDate().isEqual(today)) {
                notices.add("当天到访需确认预约余量");
            }
        }
        if (needsReservation && !request.hasIdCard()) {
            reasons.add("实名预约景点需携带身份证件");
        }
        if (request.visitorCount() > 10) {
            notices.add("团队人数超过 10 人，部分景点需走团队预约通道");
        }
        if (name.contains("长城") || name.contains("西湖")) {
            notices.add("节假日常见限流，建议错峰出行");
        }
        return new ReservationCheckResult(
                request.attractionId(), name, request.visitDate(),
                reasons.isEmpty(), needsReservation,
                needsReservation ? "官方小程序或官网实名预约" : null,
                reasons, notices);
    }
}
