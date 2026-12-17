package com.travelagent.travelplanner.runtime.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.ClientErrorQuery;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.DayCount;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.LoginLog;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.LoginQuery;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.TableStat;
import com.travelagent.travelplanner.runtime.infrastructure.persistence.LogManageMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 日志管理服务的分页口径与条件规范化。 */
@ExtendWith(MockitoExtension.class)
class LogManageServiceTest {

    @Mock
    private LogManageMapper mapper;

    @InjectMocks
    private LogManageService service;

    @Test
    void clampsPageAndSize() {
        when(mapper.findLoginLogs(any(), anyInt(), anyInt())).thenReturn(List.of());
        when(mapper.countLoginLogs(any())).thenReturn(0L);

        var result = service.pageLoginLogs(null, null, null, null, 0, 500);

        verify(mapper).findLoginLogs(any(), org.mockito.ArgumentMatchers.eq(100),
                org.mockito.ArgumentMatchers.eq(0));
        assertThat(result.page()).isEqualTo(1);
        assertThat(result.size()).isEqualTo(100);
    }

    @Test
    void normalizesEventTypeAndBlankKeyword() {
        var row = new LoginLog(1L, 7L, "demo", "LOGIN_FAILED", "密码错误", "10.0.0.8", "UA",
                LocalDateTime.now());
        when(mapper.findLoginLogs(any(), anyInt(), anyInt())).thenReturn(List.of(row));
        when(mapper.countLoginLogs(any())).thenReturn(1L);

        var result = service.pageLoginLogs(" login_failed ", "   ", null, null, 1, 20);

        ArgumentCaptor<LoginQuery> captor = ArgumentCaptor.forClass(LoginQuery.class);
        verify(mapper).findLoginLogs(captor.capture(), anyInt(), anyInt());
        assertThat(captor.getValue().eventType()).isEqualTo("LOGIN_FAILED");
        assertThat(captor.getValue().keyword()).isNull();
        assertThat(result.items()).hasSize(1);
        assertThat(result.total()).isEqualTo(1L);
    }

    @Test
    void rejectsReversedTimeWindow() {
        LocalDateTime from = LocalDateTime.of(2026, 12, 16, 12, 0);
        LocalDateTime to = LocalDateTime.of(2026, 12, 16, 10, 0);

        assertThatThrownBy(() -> service.pageLoginLogs(null, null, from, to, 1, 20))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.pageClientErrors(null, null, from, to, 1, 20))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void keepsClientErrorKindAsIs() {
        when(mapper.findClientErrors(any(), anyInt(), anyInt())).thenReturn(List.of());
        when(mapper.countClientErrors(any())).thenReturn(0L);

        service.pageClientErrors("unhandledrejection", "planner", null, null, 2, 20);

        ArgumentCaptor<ClientErrorQuery> captor = ArgumentCaptor.forClass(ClientErrorQuery.class);
        verify(mapper).findClientErrors(captor.capture(), anyInt(),
                org.mockito.ArgumentMatchers.eq(20));
        assertThat(captor.getValue().kind()).isEqualTo("unhandledrejection");
        assertThat(captor.getValue().keyword()).isEqualTo("planner");
    }

    @Test
    void overviewPadsTrendToSevenDays() {
        when(mapper.auditStat(any())).thenReturn(new TableStat(12L, 3L, 1L));
        when(mapper.loginStat(any())).thenReturn(new TableStat(30L, 4L, 2L));
        when(mapper.runtimeStat(any())).thenReturn(new TableStat(88L, 9L, 0L));
        when(mapper.errorStat(any())).thenReturn(new TableStat(2L, 0L, 0L));

        LocalDateTime today = LocalDateTime.now().toLocalDate().atStartOfDay();
        String todayKey = today.toLocalDate().toString();
        when(mapper.auditTrend(any())).thenReturn(List.of(new DayCount(todayKey, 4L)));
        when(mapper.loginTrend(any())).thenReturn(List.of());
        when(mapper.runtimeTrend(any())).thenReturn(List.of(new DayCount(todayKey, 6L)));
        when(mapper.errorTrend(any())).thenReturn(List.of());
        when(mapper.findSuspiciousIps(any(), anyInt(), anyInt())).thenReturn(List.of());

        var overview = service.overview();

        assertThat(overview.trend()).hasSize(7);
        assertThat(overview.trend().get(6).day()).isEqualTo(todayKey);
        assertThat(overview.trend().get(6).audit()).isEqualTo(4L);
        assertThat(overview.trend().get(6).runtime()).isEqualTo(6L);
        assertThat(overview.trend().get(5).audit()).isZero();
        assertThat(overview.audit().total()).isEqualTo(12L);
        assertThat(overview.login().todayIssues()).isEqualTo(2L);
    }

    @Test
    void suspectLoginClampsWindowAndThreshold() {
        when(mapper.findSuspiciousIps(any(), anyInt(), anyInt())).thenReturn(List.of());

        service.suspectLogin(0, 1);
        verify(mapper).findSuspiciousIps(any(), org.mockito.ArgumentMatchers.eq(2),
                org.mockito.ArgumentMatchers.eq(20));

        service.suspectLogin(9999, 999);
        verify(mapper).findSuspiciousIps(any(), org.mockito.ArgumentMatchers.eq(50),
                org.mockito.ArgumentMatchers.eq(20));
    }
}
