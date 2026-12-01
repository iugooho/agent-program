package com.travelagent.travelplanner.admin.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelagent.travelplanner.admin.domain.AdminModels.ReviewRecord;
import com.travelagent.travelplanner.admin.infrastructure.persistence.AdminMapper;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 审核服务单元测试：状态机与参数兜底。 */
class AdminReviewServiceTest {

    private AdminMapper adminMapper;
    private AdminReviewService service;
    private AuthenticatedUser actor;

    @BeforeEach
    void setUp() {
        adminMapper = mock(AdminMapper.class);
        service = new AdminReviewService(adminMapper);
        actor = new AuthenticatedUser(7L, "admin", "ADMIN", "session-1", List.of("ADMIN"), List.of());
    }

    private ReviewRecord record(long id, String status) {
        return new ReviewRecord(
                id, "ITINERARY", "1024", "成都三日游", "摘要", status,
                1L, "wanghr", null, null, null, LocalDateTime.now(), null);
    }

    @Test
    @DisplayName("非待审记录不能被再次决策")
    void decideRejectsNonPendingRecord() {
        when(adminMapper.findReviewById(3L)).thenReturn(record(3L, "APPROVED"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.decide(3L, "REJECTED", "重复处理", actor));

        assertEquals(ErrorCode.PARAM_INVALID, exception.errorCode());
        verify(adminMapper, never()).decideReview(anyLong(), anyString(), anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("结论只接受 APPROVED / REJECTED")
    void decideRejectsUnknownDecision() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.decide(3L, "MAYBE", null, actor));

        assertEquals(ErrorCode.PARAM_INVALID, exception.errorCode());
    }

    @Test
    @DisplayName("记录不存在时返回资源不存在")
    void decideReportsMissingRecord() {
        when(adminMapper.findReviewById(9L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.decide(9L, "APPROVED", null, actor));

        assertEquals(ErrorCode.RESOURCE_NOT_FOUND, exception.errorCode());
    }

    @Test
    @DisplayName("正常通过：记录审核人、意见并回读最新状态")
    void decideUpdatesPendingRecord() {
        when(adminMapper.findReviewById(5L))
                .thenReturn(record(5L, "PENDING"))
                .thenReturn(record(5L, "APPROVED"));
        when(adminMapper.decideReview(5L, "APPROVED", 7L, "admin", "看起来没问题")).thenReturn(1);

        ReviewRecord result = service.decide(5L, "approved", "看起来没问题", actor);

        assertEquals("APPROVED", result.status());
        verify(adminMapper).decideReview(eq(5L), eq("APPROVED"), eq(7L), eq("admin"), eq("看起来没问题"));
    }

    @Test
    @DisplayName("提交审核：标题为空直接拒绝，不落库")
    void submitRequiresTitle() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.submit("ITINERARY", "1024", "  ", null, actor));

        assertEquals(ErrorCode.PARAM_INVALID, exception.errorCode());
        verify(adminMapper, never()).insertReview(any());
    }

    @Test
    @DisplayName("提交审核：超长摘要截断到 1000 字，类型统一大写")
    void submitTruncatesLongSummary() {
        String longSummary = "游".repeat(1200);
        when(adminMapper.insertReview(any())).thenReturn(1);
        when(adminMapper.lastInsertId()).thenReturn(1L);
        when(adminMapper.findReviewById(1L)).thenReturn(record(1L, "PENDING"));

        service.submit("itinerary", "1024", "成都三日游", longSummary, actor);

        verify(adminMapper).insertReview(argThat(record ->
                record.summary().length() == 1000 && "ITINERARY".equals(record.targetType())));
    }
}
