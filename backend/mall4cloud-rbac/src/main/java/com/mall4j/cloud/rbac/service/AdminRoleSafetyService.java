package com.mall4j.cloud.rbac.service;

import com.mall4j.cloud.api.auth.dto.AuthAccountDTO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.rbac.dto.UserRoleDTO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.rbac.mapper.RoleMapper;
import com.mall4j.cloud.rbac.mapper.UserRoleMapper;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Objects;

/**
 * Administrator capability is the explicit adm-role:delete permission, while the
 * legacy super-admin identity is the enabled auth_account.is_admin flag.
 */
@Service
public class AdminRoleSafetyService {
    private static final String ADMIN_PERMISSION = "adm-role:delete";
    private final AccountFeignClient accountFeignClient;
    private final UserRoleMapper userRoleMapper;
    private final RoleMapper roleMapper;

    public AdminRoleSafetyService(AccountFeignClient accountFeignClient, UserRoleMapper userRoleMapper,
                                  RoleMapper roleMapper) {
        this.accountFeignClient = accountFeignClient;
        this.userRoleMapper = userRoleMapper;
        this.roleMapper = roleMapper;
    }

    public void assertUserRoleReplacement(UserRoleDTO request, List<Long> currentRoleIds, List<Long> nextRoleIds) {
        boolean hadAdminGrant = hasPermission(request.getUserId(), request.getSysType(), request.getTenantId(), currentRoleIds);
        // Prospective roles need not already be assigned to this user.
        boolean willHaveAdminGrant = nextRoleIds != null && !nextRoleIds.isEmpty()
                && roleMapper.rolesHavePermission(nextRoleIds, request.getSysType(), request.getTenantId(), ADMIN_PERMISSION);
        if (!hadAdminGrant || willHaveAdminGrant) return;
        if (enabledUsers(List.of(request.getUserId()), request.getSysType(), request.getTenantId()).isEmpty()) return;

        Boolean systemAdmin = authBoolean(accountFeignClient.isSystemAdmin(request.getUserId(), request.getSysType(), request.getTenantId()));
        if (Boolean.TRUE.equals(systemAdmin)) return;
        List<Long> active = enabledUsers(userRoleMapper.listUsersWithPermission(request.getSysType(), request.getTenantId(),
                ADMIN_PERMISSION, null, request.getUserId()), request.getSysType(), request.getTenantId());
        long systemAdminCount = adminCount(request.getSysType(), request.getTenantId());
        if (active.isEmpty() && systemAdminCount == 0) throw ApiV1Exception.rejected("LAST_ADMIN_PROTECTED");
    }

    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(readOnly = true)
    public boolean isLastEnabledAdmin(Long userId, Integer sysType, Long tenantId) {
        if (userId == null || userId <= 0 || !validScope(sysType, tenantId)) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        boolean superAdmin = authBoolean(accountFeignClient.isSystemAdmin(userId, sysType, tenantId));
        boolean roleAdmin = userRoleMapper.userHasPermission(userId, sysType, tenantId, null, ADMIN_PERMISSION);
        if (!superAdmin && !roleAdmin) return false;

        long systemAdmins = adminCount(sysType, tenantId);
        boolean hasOtherSystemAdmin = systemAdmins > (superAdmin ? 1 : 0);
        List<Long> roleAdminIds = userRoleMapper.listUsersWithPermission(sysType, tenantId,
                ADMIN_PERMISSION, null, userId);
        boolean hasOtherRoleAdmin = !enabledUsers(roleAdminIds, sysType, tenantId).isEmpty();
        return !hasOtherSystemAdmin && !hasOtherRoleAdmin;
    }

    private boolean validScope(Integer sysType, Long tenantId) {
        return (Objects.equals(sysType, 1) && tenantId != null && tenantId > 0)
                || (Objects.equals(sysType, 2) && tenantId == null);
    }

    public void assertRolePermissionUpdate(Long roleId, Integer sysType, Long tenantId, boolean willGrantAdminPermission) {
        if (!roleMapper.roleHasPermission(roleId, sysType, tenantId, ADMIN_PERMISSION) || willGrantAdminPermission) return;
        List<Long> affected = userRoleMapper.getUserIdsByRole(roleId);
        if (affected == null || affected.isEmpty()) return;
        List<Long> activeAffected = enabledUsers(affected, sysType, tenantId);
        if (activeAffected.isEmpty()) return;
        List<Long> remainingRoleAdmins = enabledUsers(userRoleMapper.listUsersWithPermission(sysType, tenantId,
                ADMIN_PERMISSION, roleId, null), sysType, tenantId);
        if (remainingRoleAdmins.isEmpty() && adminCount(sysType, tenantId) == 0) {
            throw ApiV1Exception.rejected("LAST_ADMIN_PROTECTED");
        }
    }

    private boolean hasPermission(Long userId, Integer sysType, Long tenantId, List<Long> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) return false;
        return userRoleMapper.userHasPermission(userId, sysType, tenantId, roleIds, ADMIN_PERMISSION);
    }

    private List<Long> enabledUsers(List<Long> ids, Integer sysType, Long tenantId) {
        if (ids == null || ids.isEmpty()) return List.of();
        AuthAccountDTO request = new AuthAccountDTO();
        request.setSysType(sysType); request.setTenantId(tenantId); request.setUserIds(ids.stream().distinct().toList());
        ServerResponseEntity<List<Long>> response = accountFeignClient.listEnabledAccountIds(request);
        if (response == null || !response.isSuccess() || response.getData() == null) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        return response.getData();
    }

    private long adminCount(Integer sysType, Long tenantId) {
        ServerResponseEntity<Long> response = accountFeignClient.countEnabledSystemAdmins(sysType, tenantId);
        if (response == null || !response.isSuccess() || response.getData() == null) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        return response.getData();
    }

    private Boolean authBoolean(ServerResponseEntity<Boolean> response) {
        if (response == null || !response.isSuccess() || response.getData() == null) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        return response.getData();
    }
}
