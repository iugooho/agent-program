package com.travelagent.travelplanner.admin.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelagent.travelplanner.admin.domain.AdminModels.AdminUser;
import com.travelagent.travelplanner.admin.infrastructure.persistence.AdminMapper;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 用户管理服务单元测试：自锁保护与状态白名单。 */
class AdminUserServiceTest {

    private AdminMapper adminMapper;
    private AdminUserService service;
    private AuthenticatedUser actor;

    @BeforeEach
    void setUp() {
        adminMapper = mock(AdminMapper.class);
        service = new AdminUserService(adminMapper);
        actor = new AuthenticatedUser(7L, "admin", "ADMIN", "session-1", List.of("ADMIN"), List.of());
    }

    private AdminUser user(long id, String status) {
        return new AdminUser(id, "user" + id, "昵称", "user" + id + "@example.com",
                "USER", status, LocalDateTime.now(), null);
    }

    @Test
    @DisplayName("不允许禁用自己：否则最后一个管理员会被锁在后台外")
    void updateStatusRejectsSelfOperation() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.updateStatus(7L, "DISABLED", actor));

        assertEquals(ErrorCode.PARAM_INVALID, exception.errorCode());
        verify(adminMapper, never()).updateUserStatus(anyLong(), anyString());
    }

    @Test
    @DisplayName("状态只接受 ACTIVE / DISABLED，DELETED 走用户自己注销")
    void updateStatusRejectsUnknownStatus() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.updateStatus(3L, "DELETED", actor));

        assertEquals(ErrorCode.PARAM_INVALID, exception.errorCode());
    }

    @Test
    @DisplayName("目标用户不存在时返回资源不存在")
    void updateStatusReportsMissingUser() {
        when(adminMapper.findUserById(3L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.updateStatus(3L, "DISABLED", actor));

        assertEquals(ErrorCode.RESOURCE_NOT_FOUND, exception.errorCode());
    }

    @Test
    @DisplayName("状态相同直接返回，不产生多余写库与日志")
    void updateStatusSkipsNoop() {
        when(adminMapper.findUserById(3L)).thenReturn(user(3L, "DISABLED"));

        AdminUser result = service.updateStatus(3L, "disabled", actor);

        assertEquals("DISABLED", result.status());
        verify(adminMapper, never()).updateUserStatus(anyLong(), anyString());
    }

    @Test
    @DisplayName("正常禁用返回更新后的状态")
    void updateStatusWritesChange() {
        when(adminMapper.findUserById(3L))
                .thenReturn(user(3L, "ACTIVE"))
                .thenReturn(user(3L, "DISABLED"));
        when(adminMapper.updateUserStatus(3L, "DISABLED")).thenReturn(1);

        AdminUser result = service.updateStatus(3L, "DISABLED", actor);

        assertEquals("DISABLED", result.status());
        verify(adminMapper).updateUserStatus(3L, "DISABLED");
    }
}
