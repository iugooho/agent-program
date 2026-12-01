package com.travelagent.travelplanner.rbac.infrastructure.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelagent.travelplanner.rbac.domain.EffectiveAuthorization;
import com.travelagent.travelplanner.rbac.infrastructure.persistence.RbacRows.PermissionRow;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 生效授权查询测试：超级管理员的免检语义在这里兜底。 */
class MyBatisRbacRepositoryTest {

    @Test
    @DisplayName("超级管理员始终拥有全部权限")
    void superAdminReceivesEveryPermission() {
        RbacMapper mapper = mock(RbacMapper.class);
        when(mapper.findRoleCodesByUser(1)).thenReturn(List.of("SUPER_ADMIN"));
        when(mapper.findPermissions()).thenReturn(List.of(
                permissionRow(1, null, "catalog.trip", "CATALOG"),
                permissionRow(2, 1L, "trip.read", "API"),
                permissionRow(3, null, "trip.export", "BUTTON")));
        MyBatisRbacRepository repository = new MyBatisRbacRepository(mapper);

        EffectiveAuthorization authorization = repository.findEffectiveAuthorization(1);

        assertEquals(List.of("SUPER_ADMIN"), authorization.roles());
        assertEquals(List.of("catalog.trip", "trip.read", "trip.export"), authorization.permissions());
        verify(mapper, never()).findPermissionCodesByUser(1);
    }

    @Test
    @DisplayName("普通用户按角色分配取权限，不走全量")
    void normalUserUsesAssignedPermissions() {
        RbacMapper mapper = mock(RbacMapper.class);
        when(mapper.findRoleCodesByUser(2)).thenReturn(List.of("USER"));
        when(mapper.findPermissionCodesByUser(2)).thenReturn(List.of("catalog.trip", "trip.read"));
        MyBatisRbacRepository repository = new MyBatisRbacRepository(mapper);

        EffectiveAuthorization authorization = repository.findEffectiveAuthorization(2);

        assertEquals(List.of("USER"), authorization.roles());
        assertEquals(List.of("catalog.trip", "trip.read"), authorization.permissions());
        verify(mapper, never()).findPermissions();
    }

    private PermissionRow permissionRow(long id, Long parentId, String code, String type) {
        return new PermissionRow(
                id,
                parentId,
                code,
                code,
                "行程规划",
                type,
                null,
                null,
                "ACTIVE",
                "LOW",
                false);
    }
}
