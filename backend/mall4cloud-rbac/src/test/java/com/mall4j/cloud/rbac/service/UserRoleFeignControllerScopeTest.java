package com.mall4j.cloud.rbac.service;

import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.rbac.dto.UserRoleDTO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.rbac.mapper.PermissionVersionMapper;
import com.mall4j.cloud.rbac.mapper.RoleMapper;
import com.mall4j.cloud.rbac.mapper.UserRoleMapper;
import com.mall4j.cloud.rbac.service.impl.UserRoleFeignController;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserRoleFeignControllerScopeTest {
    @Mock private UserRoleMapper userRoleMapper;
    @Mock private RoleMapper roleMapper;
    @Mock private PermissionVersionMapper permissionVersionMapper;
    @Mock private MenuPermissionService menuPermissionService;
    @Mock private AccountFeignClient accountFeignClient;
    @Mock private AdminRoleSafetyService adminRoleSafetyService;
    @InjectMocks private UserRoleFeignController controller;

    @Test
    void cannotAssignRoleFromAnotherTenant() {
        UserRoleDTO request = request();
        when(accountFeignClient.touchAdminScope(1, 77L)).thenReturn(ServerResponseEntity.success());
        when(userRoleMapper.getRoleIdsByScope(701L, 1, 77L)).thenReturn(List.of());
        when(roleMapper.lockRolesInScope(List.of(91L), 1, 77L)).thenReturn(List.of());

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> controller.updateByUserIdAndSysType(request));

        assertEquals("FORBIDDEN", error.getCode());
        verify(userRoleMapper, never()).deleteByUserIdAndScope(anyLong(), anyInt(), anyLong(), anyList());
        verify(userRoleMapper, never()).insertUserAndUserRole(anyLong(), anyList());
    }

    @Test
    void rejectsTenantlessMerchantRoleAssignment() {
        UserRoleDTO request = request();
        request.setTenantId(null);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> controller.saveByUserIdAndSysType(request));

        assertEquals("FORBIDDEN", error.getCode());
        verifyNoInteractions(accountFeignClient, userRoleMapper, roleMapper, adminRoleSafetyService);
    }

    @Test
    void localTransactionInvalidatesOnlyAfterCommitWhenThereIsNoGlobalTransaction() {
        UserRoleDTO request = request();
        when(accountFeignClient.touchAdminScope(1, 77L)).thenReturn(ServerResponseEntity.success());
        when(roleMapper.lockRolesInScope(List.of(91L), 1, 77L)).thenReturn(List.of(91L));
        when(userRoleMapper.insertUserAndUserRole(701L, List.of(91L))).thenReturn(1);
        TransactionSynchronizationManager.initSynchronization();
        try {
            controller.saveByUserIdAndSysType(request);
            verify(menuPermissionService, never()).clearUserPermissionsCache(anyLong(), anyInt());
            TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
            verify(menuPermissionService).clearUserPermissionsCache(701L, 1);
            verify(permissionVersionMapper).increment(701L, 1, 77L);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void replacementDeletesOnlyRoleIdsPreviouslyValidatedInTheCurrentScope() {
        UserRoleDTO request = request();
        when(accountFeignClient.touchAdminScope(1, 77L)).thenReturn(ServerResponseEntity.success());
        when(userRoleMapper.getRoleIdsByScope(701L, 1, 77L)).thenReturn(List.of(90L));
        when(roleMapper.lockRolesInScope(List.of(90L, 91L), 1, 77L)).thenReturn(List.of(90L, 91L));
        controller.updateByUserIdAndSysType(request);
        var order = inOrder(roleMapper, userRoleMapper);
        order.verify(userRoleMapper).getRoleIdsByScope(701L, 1, 77L);
        order.verify(roleMapper).lockRolesInScope(List.of(90L, 91L), 1, 77L);
        order.verify(userRoleMapper).deleteByUserIdAndScope(701L, 1, 77L, List.of(90L));
        order.verify(userRoleMapper).insertUserAndUserRole(701L, List.of(91L));
    }

    @Test
    void repeatedRoleAssignmentDoesNotNeedInsertIgnore() {
        UserRoleDTO request = request();
        when(accountFeignClient.touchAdminScope(1, 77L)).thenReturn(ServerResponseEntity.success());
        when(roleMapper.lockRolesInScope(List.of(91L), 1, 77L)).thenReturn(List.of(91L));
        when(userRoleMapper.getRoleIdsByScope(701L, 1, 77L)).thenReturn(List.of(91L));
        controller.saveByUserIdAndSysType(request);
        verify(userRoleMapper, never()).insertUserAndUserRole(anyLong(), anyList());
    }

    private UserRoleDTO request() {
        UserRoleDTO dto = new UserRoleDTO();
        dto.setUserId(701L);
        dto.setRoleIds(List.of(91L));
        dto.setSysType(1);
        dto.setTenantId(77L);
        return dto;
    }
}
