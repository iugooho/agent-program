package com.travelagent.travelplanner.stats.application;

import com.travelagent.travelplanner.stats.domain.StatsSegmentModels;
import com.travelagent.travelplanner.stats.infrastructure.persistence.StatsSegmentMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 用户画像分组：按最近活跃程度把有埋点的用户切成四档，给大屏出分组看板。
 *
 * <p>口径（全部相对「现在」计算，可配）：</p>
 * <ul>
 *   <li>高频活跃：近 {@code active-days} 天有事件，且事件数 ≥ {@code heavy-threshold}</li>
 *   <li>活跃：近 {@code active-days} 天有事件，但没到高频门槛</li>
 *   <li>沉默：{@code active-days}～{@code silent-days} 天之间活跃过</li>
 *   <li>流失：{@code silent-days} 天以前活跃过（仍落在 {@code window-days} 统计窗口内）</li>
 * </ul>
 *
 * <p>窗口外的用户不参与统计——历史埋点被清理后不该继续算进流失，否则分母越来越虚。</p>
 */
@Service
public class StatsSegmentService {

    private static final String HEAVY_ACTIVE = "HEAVY_ACTIVE";
    private static final String ACTIVE = "ACTIVE";
    private static final String SILENT = "SILENT";
    private static final String CHURNED = "CHURNED";

    /** 分组展示顺序与中文名，固定下来前端柱子不会跳来跳去。 */
    private static final Map<String, String> LABELS = new LinkedHashMap<>();

    static {
        LABELS.put(HEAVY_ACTIVE, "高频活跃");
        LABELS.put(ACTIVE, "活跃");
        LABELS.put(SILENT, "沉默");
        LABELS.put(CHURNED, "流失");
    }

    private final StatsSegmentMapper segmentMapper;
    private final int windowDays;
    private final int activeDays;
    private final int silentDays;
    private final int heavyThreshold;

    /**
     * 创建服务。
     *
     * @param segmentMapper 画像分组 Mapper
     * @param windowDays 统计窗口天数
     * @param activeDays 活跃判定天数
     * @param silentDays 沉默判定天数
     * @param heavyThreshold 高频活跃的事件数门槛
     */
    public StatsSegmentService(
            StatsSegmentMapper segmentMapper,
            @Value("${app.stats.segment.window-days:90}") int windowDays,
            @Value("${app.stats.segment.active-days:7}") int activeDays,
            @Value("${app.stats.segment.silent-days:30}") int silentDays,
            @Value("${app.stats.segment.heavy-threshold:30}") int heavyThreshold) {
        this.segmentMapper = segmentMapper;
        this.windowDays = windowDays;
        this.activeDays = activeDays;
        this.silentDays = silentDays;
        this.heavyThreshold = heavyThreshold;
    }

    /**
     * 计算各分组的用户数与占比。
     *
     * @return 分组总览，顺序固定为高频活跃、活跃、沉默、流失
     */
    public StatsSegmentModels.SegmentView overview() {
        LocalDateTime now = LocalDateTime.now();
        List<StatsSegmentModels.SegmentRow> rows = segmentMapper.summarize(
                now.minusDays(windowDays),
                now.minusDays(activeDays),
                now.minusDays(silentDays),
                heavyThreshold);

        Map<String, StatsSegmentModels.SegmentRow> bySegment = new LinkedHashMap<>();
        long totalUsers = 0L;
        for (StatsSegmentModels.SegmentRow row : rows) {
            bySegment.put(row.segment(), row);
            totalUsers += row.userCount();
        }

        List<StatsSegmentModels.SegmentSummary> segments = new ArrayList<>();
        for (Map.Entry<String, String> entry : LABELS.entrySet()) {
            StatsSegmentModels.SegmentRow row = bySegment.get(entry.getKey());
            long userCount = row == null ? 0L : row.userCount();
            long eventCount = row == null ? 0L : row.eventCount();
            double avgEventCount = row == null ? 0D : row.avgEventCount();
            segments.add(new StatsSegmentModels.SegmentSummary(
                    entry.getKey(),
                    entry.getValue(),
                    userCount,
                    eventCount,
                    round(avgEventCount),
                    share(userCount, totalUsers)));
        }
        return new StatsSegmentModels.SegmentView(totalUsers, windowDays, segments);
    }

    private double share(long userCount, long totalUsers) {
        if (totalUsers <= 0L) {
            return 0D;
        }
        return Math.round(userCount * 1000D / totalUsers) / 10D;
    }

    private double round(double value) {
        return Math.round(value * 10D) / 10D;
    }
}
