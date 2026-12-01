package com.travelagent.travelplanner.stats.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelagent.travelplanner.stats.domain.StatsSegmentModels;
import com.travelagent.travelplanner.stats.infrastructure.persistence.StatsSegmentMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 画像分组服务单元测试：占比、补零与窗口参数。 */
class StatsSegmentServiceTest {

    private StatsSegmentMapper segmentMapper;
    private StatsSegmentService service;

    @BeforeEach
    void setUp() {
        segmentMapper = mock(StatsSegmentMapper.class);
        service = new StatsSegmentService(segmentMapper, 90, 7, 30, 30);
    }

    @Test
    @DisplayName("四个分组固定顺序返回，没有数据的分组补零而不是消失")
    void fillsMissingSegments() {
        when(segmentMapper.summarize(any(), any(), any(), anyInt())).thenReturn(List.of(
                new StatsSegmentModels.SegmentRow("ACTIVE", 30L, 300L, 10.0D)));

        StatsSegmentModels.SegmentView view = service.overview();

        assertEquals(30L, view.totalUsers());
        assertEquals(90, view.windowDays());
        assertEquals(List.of("HEAVY_ACTIVE", "ACTIVE", "SILENT", "CHURNED"),
                view.segments().stream().map(StatsSegmentModels.SegmentSummary::segment).toList());
        assertEquals(List.of("高频活跃", "活跃", "沉默", "流失"),
                view.segments().stream().map(StatsSegmentModels.SegmentSummary::label).toList());
        assertEquals(0L, view.segments().get(0).userCount());
        assertEquals(30L, view.segments().get(1).userCount());
        assertEquals(100D, view.segments().get(1).share());
    }

    @Test
    @DisplayName("占比按人数算，保留一位小数")
    void computesShareWithOneDecimal() {
        when(segmentMapper.summarize(any(), any(), any(), anyInt())).thenReturn(List.of(
                new StatsSegmentModels.SegmentRow("HEAVY_ACTIVE", 1L, 90L, 90.0D),
                new StatsSegmentModels.SegmentRow("ACTIVE", 2L, 40L, 20.0D)));

        StatsSegmentModels.SegmentView view = service.overview();

        assertEquals(3L, view.totalUsers());
        assertEquals(33.3D, view.segments().get(0).share());
        assertEquals(66.7D, view.segments().get(1).share());
    }

    @Test
    @DisplayName("没有任何埋点时不抛除零，全部为 0")
    void handlesEmptyData() {
        when(segmentMapper.summarize(any(), any(), any(), anyInt())).thenReturn(List.of());

        StatsSegmentModels.SegmentView view = service.overview();

        assertEquals(0L, view.totalUsers());
        assertEquals(4, view.segments().size());
        view.segments().forEach(segment -> {
            assertEquals(0L, segment.userCount());
            assertEquals(0D, segment.share());
        });
    }

    @Test
    @DisplayName("窗口参数按配置下推：90 天窗口、7 天活跃、30 天沉默、30 次高频门槛")
    void passesConfiguredThresholds() {
        when(segmentMapper.summarize(any(), any(), any(), anyInt())).thenReturn(List.of());
        LocalDateTime before = LocalDateTime.now().minusDays(90);

        service.overview();

        ArgumentCaptor<LocalDateTime> windowStart = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> activeSince = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> silentSince = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(segmentMapper).summarize(windowStart.capture(), activeSince.capture(),
                silentSince.capture(), eq(30));

        assertFalse(windowStart.getValue().isBefore(before.minusMinutes(1)));
        assertTrue(silentSince.getValue().isAfter(windowStart.getValue()));
        assertTrue(activeSince.getValue().isAfter(silentSince.getValue()));
    }
}
