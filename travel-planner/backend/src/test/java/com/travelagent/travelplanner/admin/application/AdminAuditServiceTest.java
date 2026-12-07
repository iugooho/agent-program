package com.travelagent.travelplanner.admin.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelagent.travelplanner.admin.domain.AdminModels.AuditLog;
import com.travelagent.travelplanner.admin.domain.AdminModels.AuditOverview;
import com.travelagent.travelplanner.admin.infrastructure.persistence.AdminMapper;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 审计服务单元测试：参数兜底、详情不存在与查询条件传递。 */
class AdminAuditServiceTest {

    private AdminMapper adminMapper;
    private AdminAuditService service;

    @BeforeEach
    void setUp() {
        adminMapper = mock(AdminMapper.class);
        service = new AdminAuditService(adminMapper);
    }

    private AuditLog log(long id) {
        return new AuditLog(
                id, 7L, "admin", "ADMIN", "PUT /api/v1/admin/users/3/status",
                "USER", "3", "账号状态变更", "PUT", "/api/v1/admin/users/3/status",
                200, "127.0.0.1", LocalDateTime.now());
    }

    @Test
    @DisplayName("结束时间早于开始时间时拒绝查询")
    void pageRejectsReversedTimeRange() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.page("admin", null, null, null, null,
                        LocalDateTime.now(), LocalDateTime.now().minusMinutes(1), 1, 20));

        assertEquals(ErrorCode.PARAM_INVALID, exception.errorCode());
    }

    @Test
    @DisplayName("日志不存在时返回资源不存在")
    void getByIdReportsMissingLog() {
        when(adminMapper.findAuditLogById(99L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class, () -> service.getById(99L));

        assertEquals(ErrorCode.RESOURCE_NOT_FOUND, exception.errorCode());
    }

    @Test
    @DisplayName("按主键回读日志详情")
    void getByIdReturnsExistingLog() {
        when(adminMapper.findAuditLogById(5L)).thenReturn(log(5L));

        AuditLog result = service.getById(5L);

        assertEquals(5L, result.id());
        assertEquals("admin", result.actorName());
    }

    @Test
    @DisplayName("概览统计复用当前筛选条件")
    void overviewPassesFiltersToMapper() {
        AuditOverview overview = new AuditOverview(12, 10, 1, 1, 3);
        when(adminMapper.auditOverview(any())).thenReturn(overview);

        AuditOverview result = service.overview(
                "admin", "PUT", "/users", "USER", 200,
                LocalDateTime.now().minusDays(1), LocalDateTime.now());

        assertEquals(12, result.total());
        assertEquals(3, result.distinctActors());
        verify(adminMapper).auditOverview(any());
    }

    @Test
    @DisplayName("导出最多取 5000 条且不翻页")
    void exportUsesFixedLimit() {
        when(adminMapper.findAuditLogs(any(), eq(5000), eq(0))).thenReturn(List.of(log(1L)));

        List<AuditLog> result = service.export(
                null, null, null, null, null, null, null);

        assertEquals(1, result.size());
        verify(adminMapper).findAuditLogs(any(), eq(5000), eq(0));
    }
}
