package com.mall4j.cloud.rbac.service;

import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.rbac.mapper.MenuMapper;
import com.mall4j.cloud.rbac.mapper.MenuPermissionMapper;
import com.mall4j.cloud.rbac.mapper.PermissionVersionMapper;
import com.mall4j.cloud.rbac.mapper.RoleMapper;
import com.mall4j.cloud.rbac.mapper.RoleMenuMapper;
import com.mall4j.cloud.rbac.mapper.UserRoleMapper;
import com.mall4j.cloud.rbac.model.Role;
import com.mall4j.cloud.rbac.service.impl.RoleServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RoleServiceImplSafetyTest {
    @Mock private RoleMapper roleMapper;
    @Mock private RoleMenuMapper roleMenuMapper;
    @Mock private UserRoleMapper userRoleMapper;
    @Mock private PermissionVersionMapper permissionVersionMapper;
    @Mock private MenuPermissionService menuPermissionService;
    @Mock private AccountFeignClient accountFeignClient;
    @Mock private MenuMapper menuMapper;
    @Mock private MenuPermissionMapper menuPermissionMapper;
    @Mock private AdminRoleSafetyService adminRoleSafetyService;
    @InjectMocks private RoleServiceImpl service;

    @Test
    void referencedRoleCannotBeDeleted() {
        when(accountFeignClient.touchAdminScope(1, 77L)).thenReturn(ServerResponseEntity.success());
        when(roleMapper.lockByIdInScope(501L, 1, 77L)).thenReturn(new Role());
        when(roleMapper.countAssignments(501L)).thenReturn(2L);

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.deleteById(501L, 1, 77L));

        assertEquals("RESOURCE_IN_USE", error.getCode());
        verify(adminRoleSafetyService).assertRolePermissionUpdate(501L, 1, 77L, false);
        verify(roleMapper, never()).deleteInScope(anyLong(), anyInt(), anyLong());
    }

    @Test
    void foreignTenantRoleCannotBeDeleted() {
        when(accountFeignClient.touchAdminScope(1, 77L)).thenReturn(ServerResponseEntity.success());
        when(roleMapper.lockByIdInScope(501L, 1, 77L)).thenReturn(null);
        when(roleMapper.exists(501L)).thenReturn(true);

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.deleteById(501L, 1, 77L));

        assertEquals("FORBIDDEN", error.getCode());
        verify(roleMapper, never()).countAssignments(anyLong());
        verifyNoInteractions(roleMenuMapper, userRoleMapper, adminRoleSafetyService);
    }

    @Test
    void replacingGrantsDoesNotRequireMetadataToChange() {
        Role updated = role(1, 77L); updated.setRoleId(501L);
        when(accountFeignClient.touchAdminScope(1, 77L)).thenReturn(ServerResponseEntity.success());
        when(roleMapper.lockByIdInScope(501L, 1, 77L)).thenReturn(updated);
        when(userRoleMapper.getUserIdsByRole(501L)).thenReturn(List.of(9L));
        // MySQL reports zero changed rows for identical role name/remark/time.
        when(roleMapper.updateInScope(updated, 1, 77L)).thenReturn(0);

        assertDoesNotThrow(() -> service.update(updated, List.of(), List.of(), 1, 77L));

        verify(adminRoleSafetyService).assertRolePermissionUpdate(501L, 1, 77L, false);
        verify(roleMenuMapper).deleteByRoleId(501L);
        verify(permissionVersionMapper).incrementForUsers(List.of(9L), 1, 77L);
    }

    @Test
    void roleCannotBeAssignedAcrossBusinessTypeMenusOrPermissions() {
        when(accountFeignClient.touchAdminScope(1, 77L)).thenReturn(ServerResponseEntity.success());
        when(menuMapper.countByIdsInScope(List.of(30L), 1)).thenReturn(0L);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.save(role(1, 77L), List.of(30L), List.of()));

        assertEquals("FORBIDDEN", error.getCode());
        verify(roleMapper, never()).save(any());
        verifyNoInteractions(roleMenuMapper);
    }

    private Role role(int sysType, long tenantId) {
        Role role = new Role(); role.setBizType(sysType); role.setTenantId(tenantId); role.setRoleName("运营"); return role;
    }
}
