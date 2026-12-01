package com.travelagent.travelplanner.profile.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.profile.config.ProfileProperties;
import com.travelagent.travelplanner.profile.domain.ProfileRepository;
import com.travelagent.travelplanner.profile.domain.UserEventCommand;
import com.travelagent.travelplanner.profile.domain.UserEventDraft;
import com.travelagent.travelplanner.stats.application.StatsEventRecorder;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 埋点采集：校验、权重折算、单日上限与实时特征累加。 */
class UserEventServiceTest {

    private ProfileRepository repository;
    private UserPortraitService profileService;
    private StatsEventRecorder statsEventRecorder;
    private UserEventService service;

    @BeforeEach
    void setUp() {
        repository = mock(ProfileRepository.class);
        profileService = mock(UserPortraitService.class);
        statsEventRecorder = mock(StatsEventRecorder.class);
        ProfileProperties properties = new ProfileProperties(
                20, 500, 1.0, 10.0, 14.0, 5, 50, 20, Duration.ofSeconds(10));
        service = new UserEventService(repository, properties, profileService, statsEventRecorder);
    }

    @Test
    @DisplayName("点赞、收藏、分享按各自权重累加实时特征")
    void recordsWeightedFeatures() {
        when(repository.countEventsSince(anyLong(), any())).thenReturn(0);
        when(repository.countEvents(anyLong())).thenReturn(3);

        int accepted = service.record(7L, List.of(
                command("LIKE", null),
                command("FAVORITE", null),
                command("SHARE", null)));

        assertThat(accepted).isEqualTo(3);
        verify(repository, times(3)).append(any(UserEventDraft.class));
        ArgumentCaptor<Double> weights = ArgumentCaptor.forClass(Double.class);
        verify(repository, times(3)).increaseFeature(
                eq(7L), any(UserEventDraft.class), weights.capture(), any(LocalDateTime.class));
        assertThat(weights.getAllValues()).containsExactly(3.0, 5.0, 4.0);
        verify(profileService).invalidate(7L);
    }

    @Test
    @DisplayName("停留时长按分钟折算，并受单次分钟上限约束")
    void dwellIsConvertedToMinutes() {
        when(repository.countEventsSince(anyLong(), any())).thenReturn(0);

        service.record(7L, List.of(command("DWELL", 600_000)));

        ArgumentCaptor<Double> weights = ArgumentCaptor.forClass(Double.class);
        verify(repository).increaseFeature(
                eq(7L), any(UserEventDraft.class), weights.capture(), any(LocalDateTime.class));
        assertThat(weights.getValue()).isEqualTo(10.0);
    }

    @Test
    @DisplayName("导出行为同时写入大屏导出统计")
    void exportEventWritesStats() {
        when(repository.countEventsSince(anyLong(), any())).thenReturn(0);

        service.record(7L, List.of(
                new UserEventCommand("EXPORT", "ITINERARY", "PDF", "PDF", null, null)));

        verify(statsEventRecorder).recordExportCompleted("PDF", 7L);
    }

    @Test
    @DisplayName("空批次与超长批次直接拒绝")
    void rejectsInvalidBatch() {
        assertThatThrownBy(() -> service.record(7L, List.of()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.PARAM_INVALID);
        assertThatThrownBy(() -> service.record(7L, java.util.Collections.nCopies(
                21, command("CLICK", null))))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.PARAM_INVALID);
        verify(repository, never()).append(any(UserEventDraft.class));
    }

    @Test
    @DisplayName("不支持的行为类型给出明确文案")
    void rejectsUnknownType() {
        assertThatThrownBy(() -> service.record(7L, List.of(command("UNKNOWN", null))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不支持的行为类型");
    }

    @Test
    @DisplayName("超过单日上限返回限流错误")
    void rejectsWhenDailyCapReached() {
        when(repository.countEventsSince(anyLong(), any())).thenReturn(499);

        assertThatThrownBy(() -> service.record(7L, List.of(
                command("CLICK", null), command("CLICK", null))))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.RATE_LIMITED);
        verify(repository, never()).increaseFeature(anyLong(), any(), anyDouble(), any());
    }

    private UserEventCommand command(String type, Integer dwellMs) {
        return new UserEventCommand(type, "ATTRACTION", "1024", "西湖", dwellMs, null);
    }
}
