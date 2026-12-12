package com.mall4j.cloud.rbac.service.impl;

import cn.hutool.core.collection.CollectionUtil;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.common.database.util.PageUtil;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.rbac.mapper.RoleMenuMapper;
import com.mall4j.cloud.rbac.mapper.MenuMapper;
import com.mall4j.cloud.rbac.mapper.MenuPermissionMapper;
import com.mall4j.cloud.rbac.mapper.UserRoleMapper;
import com.mall4j.cloud.rbac.model.Role;
import com.mall4j.cloud.rbac.mapper.RoleMapper;
import com.mall4j.cloud.rbac.mapper.PermissionVersionMapper;
import com.mall4j.cloud.rbac.model.RoleMenu;
import com.mall4j.cloud.rbac.service.RoleService;
import com.mall4j.cloud.rbac.service.AdminRoleSafetyService;
import com.mall4j.cloud.rbac.vo.RoleVO;
import org.springframework.stereotype.Service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import io.seata.spring.annotation.GlobalTransactional;
import com.mall4j.cloud.api.rbac.util.GlobalPermissionCacheInvalidation;
import com.mall4j.cloud.rbac.service.MenuPermissionService;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 角色
 *
 * @author FrozenWatermelon
 * @date 2020-09-17 19:15:44
 */
@Service
public class RoleServiceImpl implements RoleService {

    @Autowired
    private RoleMapper roleMapper;

    @Autowired
    private RoleMenuMapper roleMenuMapper;

    @Autowired
    private UserRoleMapper userRoleMapper;

    @Autowired
    private PermissionVersionMapper permissionVersionMapper;

    @Autowired
    private MenuPermissionService menuPermissionService;

    @Autowired
    private AccountFeignClient accountFeignClient;

    @Autowired
    private MenuMapper menuMapper;

    @Autowired
    private MenuPermissionMapper menuPermissionMapper;

    @Autowired
    private AdminRoleSafetyService adminRoleSafetyService;

    @Override
    public PageVO<RoleVO> page(PageDTO pageDTO, Integer sysType, Long tenantId) {
        return PageUtil.doPage(pageDTO, () -> roleMapper.list(sysType, tenantId));
    }

    @Override
    public List<RoleVO> list(Integer sysType, Long tenantId) {
        return roleMapper.list(sysType, tenantId);
    }

    @Override
    public RoleVO getByRoleId(Long roleId, Integer sysType, Long tenantId) {
        RoleVO role = roleMapper.getByRoleIdInScope(roleId, sysType, tenantId);
        if (role == null) throw ApiV1Exception.rejected(roleMapper.exists(roleId) ? "FORBIDDEN" : "NOT_FOUND");
        List<RoleMenu> roleMenus = roleMenuMapper.getByRoleId(roleId);
        role.setMenuIds(roleMenus.stream().filter(roleMenu -> roleMenu.getMenuId() != null).map(RoleMenu::getMenuId).collect(Collectors.toList()));
        role.setMenuPermissionIds(roleMenus.stream().filter(roleMenu -> roleMenu.getMenuPermissionId() != null).map(RoleMenu::getMenuPermissionId).collect(Collectors.toList()));
        return role;
    }

    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public void save(Role role, List<Long> menuIds, List<Long> menuPermissionIds) {
        requireScope(role.getBizType(), role.getTenantId());
        touchScope(role.getBizType(), role.getTenantId());
        List<Long> normalizedMenus = normalizeIds(menuIds, "menuIds");
        List<Long> normalizedPermissions = normalizeIds(menuPermissionIds, "menuPermissionIds");
        validateAssignments(normalizedMenus, normalizedPermissions, role.getBizType());
        roleMapper.save(role);
        insertMenuAndPermission(role.getRoleId(), normalizedMenus, normalizedPermissions);
    }


    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public void update(Role role, List<Long> menuIds, List<Long> menuPermissionIds, Integer sysType, Long tenantId) {
        requireScope(sysType, tenantId);
        if (!java.util.Objects.equals(role.getBizType(), sysType)
                || !java.util.Objects.equals(role.getTenantId(), tenantId)) throw ApiV1Exception.rejected("FORBIDDEN");
        touchScope(sysType, tenantId);
        if (roleMapper.lockByIdInScope(role.getRoleId(), sysType, tenantId) == null) {
            throw ApiV1Exception.rejected(roleMapper.exists(role.getRoleId()) ? "FORBIDDEN" : "NOT_FOUND");
        }
        List<Long> normalizedMenus = normalizeIds(menuIds, "menuIds");
        List<Long> permissionIds = normalizeIds(menuPermissionIds, "menuPermissionIds");
        validateAssignments(normalizedMenus, permissionIds, sysType);
        List<String> requestedPermissions = permissionIds.isEmpty() ? List.of()
                : menuPermissionMapper.listPermissionsByIdsInScope(permissionIds, sysType);
        boolean willGrantAdminPermission = !permissionIds.isEmpty()
                && requestedPermissions != null && requestedPermissions.contains("adm-role:delete");
        adminRoleSafetyService.assertRolePermissionUpdate(role.getRoleId(), sysType, tenantId, willGrantAdminPermission);
        List<Long> assignedUsers = userRoleMapper.getUserIdsByRole(role.getRoleId());
        // The scoped role row is already locked above. MySQL changed-row mode
        // returns zero when only grants change and metadata stays identical.
        roleMapper.updateInScope(role, sysType, tenantId);
        roleMenuMapper.deleteByRoleId(role.getRoleId());
        insertMenuAndPermission(role.getRoleId(), normalizedMenus, permissionIds);
        bumpPermissionVersions(assignedUsers, sysType, tenantId);
    }

    private void insertMenuAndPermission(Long roleId, List<Long> menuIds, List<Long> menuPermissionIds) {
        if (CollectionUtil.isNotEmpty(menuIds)) {
            List<RoleMenu> roleMenus = menuIds.stream().map(menuId -> {
                RoleMenu roleMenu = new RoleMenu();
                roleMenu.setRoleId(roleId);
                roleMenu.setMenuId(menuId);
                return roleMenu;
            }).collect(Collectors.toList());
            roleMenuMapper.insertBatch(roleMenus);
        }

        if (CollectionUtil.isNotEmpty(menuPermissionIds)) {
            List<RoleMenu> roleMenus = menuPermissionIds.stream().map(menuPermissionId -> {
                RoleMenu roleMenu = new RoleMenu();
                roleMenu.setRoleId(roleId);
                roleMenu.setMenuPermissionId(menuPermissionId);
                return roleMenu;
            }).collect(Collectors.toList());
            roleMenuMapper.insertBatch(roleMenus);
        }
    }

    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public void deleteById(Long roleId, Integer sysType, Long tenantId) {
        touchScope(sysType, tenantId);
        if (roleMapper.lockByIdInScope(roleId, sysType, tenantId) == null) {
            throw ApiV1Exception.rejected(roleMapper.exists(roleId) ? "FORBIDDEN" : "NOT_FOUND");
        }
        adminRoleSafetyService.assertRolePermissionUpdate(roleId, sysType, tenantId, false);
        if (roleMapper.countAssignments(roleId) > 0) throw ApiV1Exception.rejected("RESOURCE_IN_USE");
        if (roleMapper.deleteInScope(roleId, sysType, tenantId) != 1) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        roleMenuMapper.deleteByRoleId(roleId);
    }

    @Override
    public Integer getBizType(Long roleId) {
        return roleMapper.getBizType(roleId);
    }

    private void touchScope(Integer sysType, Long tenantId) {
        ServerResponseEntity<Void> response = accountFeignClient.touchAdminScope(sysType, tenantId);
        if (response == null || !response.isSuccess()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
    }

    private void requireScope(Integer sysType, Long tenantId) {
        if (!(java.util.Objects.equals(sysType, 1) && tenantId != null && tenantId > 0)
                && !(java.util.Objects.equals(sysType, 2) && tenantId == null)) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
    }

    private void validateAssignments(List<Long> menuIds, List<Long> permissionIds, Integer sysType) {
        List<Long> normalizedMenus = normalizeIds(menuIds, "menuIds");
        List<Long> normalizedPermissions = normalizeIds(permissionIds, "menuPermissionIds");
        if (!normalizedMenus.isEmpty() && menuMapper.countByIdsInScope(normalizedMenus, sysType) != normalizedMenus.size()) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        if (!normalizedPermissions.isEmpty()
                && menuPermissionMapper.countByIdsInScope(normalizedPermissions, sysType) != normalizedPermissions.size()) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
    }

    private List<Long> normalizeIds(List<Long> ids, String field) {
        if (ids == null || ids.isEmpty()) return List.of();
        if (ids.stream().anyMatch(id -> id == null || id <= 0)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "ID必须为正整数");
        }
        return ids.stream().distinct().sorted().toList();
    }

    private void bumpPermissionVersions(List<Long> userIds, Integer sysType, Long tenantId) {
        if (userIds == null || userIds.isEmpty()) return;
        List<Long> distinctUsers = userIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (distinctUsers.isEmpty()) return;
        permissionVersionMapper.incrementForUsers(distinctUsers, sysType, tenantId);
        GlobalPermissionCacheInvalidation.afterCompletion(() -> distinctUsers.forEach(
                userId -> menuPermissionService.clearUserPermissionsCache(userId, sysType)));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() {
                    distinctUsers.forEach(userId -> menuPermissionService.clearUserPermissionsCache(userId, sysType));
                }
            });
        } else {
            distinctUsers.forEach(userId -> menuPermissionService.clearUserPermissionsCache(userId, sysType));
        }
    }
}
