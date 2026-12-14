package com.mall4j.cloud.rbac.service;

import com.mall4j.cloud.api.auth.dto.AuthAccountDTO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.rbac.dto.UserRoleDTO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.rbac.mapper.RoleMapper;
import com.mall4j.cloud.rbac.mapper.UserRoleMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminRoleSafetyServiceTest {
    @Mock private AccountFeignClient accountFeignClient;
    @Mock private UserRoleMapper userRoleMapper;
    @Mock private RoleMapper roleMapper;

    @Test
    void disablingTheOnlyEnabledRoleAdministratorIsProtected() {
        AdminRoleSafetyService service = new AdminRoleSafetyService(accountFeignClient, userRoleMapper, roleMapper);
        when(accountFeignClient.isSystemAdmin(88L, 1, 77L)).thenReturn(ServerResponseEntity.success(false));
        when(userRoleMapper.userHasPermission(88L, 1, 77L, null, "adm-role:delete")).thenReturn(true);
        when(userRoleMapper.listUsersWithPermission(1, 77L, "adm-role:delete", null, 88L)).thenReturn(List.of());
        when(accountFeignClient.countEnabledSystemAdmins(1, 77L)).thenReturn(ServerResponseEntity.success(0L));

        assertTrue(service.isLastEnabledAdmin(88L, 1, 77L));
    }

    @Test
    void anOtherActiveRoleAdministratorAllowsDeactivation() {
        AdminRoleSafetyService service = new AdminRoleSafetyService(accountFeignClient, userRoleMapper, roleMapper);
        when(accountFeignClient.isSystemAdmin(88L, 1, 77L)).thenReturn(ServerResponseEntity.success(false));
        when(userRoleMapper.userHasPermission(88L, 1, 77L, null, "adm-role:delete")).thenReturn(true);
        when(userRoleMapper.listUsersWithPermission(1, 77L, "adm-role:delete", null, 88L)).thenReturn(List.of(89L));
        when(accountFeignClient.listEnabledAccountIds(any(AuthAccountDTO.class))).thenReturn(ServerResponseEntity.success(List.of(89L)));
        when(accountFeignClient.countEnabledSystemAdmins(1, 77L)).thenReturn(ServerResponseEntity.success(0L));

        assertFalse(service.isLastEnabledAdmin(88L, 1, 77L));
        ArgumentCaptor<AuthAccountDTO> request = ArgumentCaptor.forClass(AuthAccountDTO.class);
        verify(accountFeignClient).listEnabledAccountIds(request.capture());
        assertEquals(List.of(89L), request.getValue().getUserIds());
        assertEquals(77L, request.getValue().getTenantId());
    }

    @Test
    void crossShopAdminCheckIsRejected() {
        AdminRoleSafetyService service = new AdminRoleSafetyService(accountFeignClient, userRoleMapper, roleMapper);
        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.isLastEnabledAdmin(88L, 1, null));
        assertEquals("FORBIDDEN", error.getCode());
        verifyNoInteractions(accountFeignClient, userRoleMapper, roleMapper);
    }

    @Test
    void removingTheLastActiveAdminRoleGrantIsProtected() {
        AdminRoleSafetyService service = new AdminRoleSafetyService(accountFeignClient, userRoleMapper, roleMapper);
        UserRoleDTO request = new UserRoleDTO(); request.setUserId(88L); request.setSysType(1); request.setTenantId(77L);
        when(userRoleMapper.userHasPermission(88L, 1, 77L, List.of(12L), "adm-role:delete")).thenReturn(true);
        when(accountFeignClient.isSystemAdmin(88L, 1, 77L)).thenReturn(ServerResponseEntity.success(false));
        when(accountFeignClient.listEnabledAccountIds(any(AuthAccountDTO.class))).thenReturn(ServerResponseEntity.success(List.of(88L)));
        when(userRoleMapper.listUsersWithPermission(1, 77L, "adm-role:delete", null, 88L)).thenReturn(List.of());
        when(accountFeignClient.countEnabledSystemAdmins(1, 77L)).thenReturn(ServerResponseEntity.success(0L));

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.assertUserRoleReplacement(request, List.of(12L), List.of()));

        assertEquals("LAST_ADMIN_PROTECTED", error.getCode());
    }

    @Test
    void lastAdministratorCanMoveToAnUnassignedRoleWithTheSameAdminGrant() {
        AdminRoleSafetyService service = new AdminRoleSafetyService(accountFeignClient, userRoleMapper, roleMapper);
        UserRoleDTO request = new UserRoleDTO(); request.setUserId(88L); request.setSysType(1); request.setTenantId(77L);
        when(userRoleMapper.userHasPermission(88L, 1, 77L, List.of(12L), "adm-role:delete")).thenReturn(true);
        when(roleMapper.rolesHavePermission(List.of(13L), 1, 77L, "adm-role:delete")).thenReturn(true);

        assertDoesNotThrow(() -> service.assertUserRoleReplacement(request, List.of(12L), List.of(13L)));

        verifyNoInteractions(accountFeignClient);
        verify(userRoleMapper, never()).userHasPermission(88L, 1, 77L, List.of(13L), "adm-role:delete");
    }

    @Test
    void replacingTheLastAdminRoleWithAnOrdinaryRoleIsRejected() {
        AdminRoleSafetyService service = new AdminRoleSafetyService(accountFeignClient, userRoleMapper, roleMapper);
        UserRoleDTO request = new UserRoleDTO(); request.setUserId(88L); request.setSysType(1); request.setTenantId(77L);
        when(userRoleMapper.userHasPermission(88L, 1, 77L, List.of(12L), "adm-role:delete")).thenReturn(true);
        when(roleMapper.rolesHavePermission(List.of(14L), 1, 77L, "adm-role:delete")).thenReturn(false);
        when(accountFeignClient.listEnabledAccountIds(any(AuthAccountDTO.class))).thenReturn(ServerResponseEntity.success(List.of(88L)));
        when(accountFeignClient.isSystemAdmin(88L, 1, 77L)).thenReturn(ServerResponseEntity.success(false));
        when(userRoleMapper.listUsersWithPermission(1, 77L, "adm-role:delete", null, 88L)).thenReturn(List.of());
        when(accountFeignClient.countEnabledSystemAdmins(1, 77L)).thenReturn(ServerResponseEntity.success(0L));

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.assertUserRoleReplacement(request, List.of(12L), List.of(14L)));
        assertEquals("LAST_ADMIN_PROTECTED", error.getCode());
    }
}
