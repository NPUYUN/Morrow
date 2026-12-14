package com.mall4j.cloud.rbac.service.impl;

import cn.hutool.core.collection.CollUtil;
import com.mall4j.cloud.api.rbac.dto.UserRoleDTO;
import com.mall4j.cloud.api.rbac.feign.UserRoleFeignClient;
import com.mall4j.cloud.api.rbac.util.GlobalPermissionCacheInvalidation;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.rbac.mapper.PermissionVersionMapper;
import com.mall4j.cloud.rbac.mapper.RoleMapper;
import com.mall4j.cloud.rbac.mapper.UserRoleMapper;
import com.mall4j.cloud.rbac.service.MenuPermissionService;
import com.mall4j.cloud.rbac.service.AdminRoleSafetyService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.RestController;
import io.seata.spring.annotation.GlobalTransactional;

import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashSet;

/**
 * @author FrozenWatermelon
 * @date 2020/7/15
 */
@RestController
public class UserRoleFeignController implements UserRoleFeignClient {

	@Autowired
	private UserRoleMapper userRoleMapper;
	@Autowired
	private RoleMapper roleMapper;
	@Autowired
	private PermissionVersionMapper permissionVersionMapper;
	@Autowired
	private MenuPermissionService menuPermissionService;
	@Autowired
	private AccountFeignClient accountFeignClient;
	@Autowired
	private AdminRoleSafetyService adminRoleSafetyService;

	@Override
	@GlobalTransactional(rollbackFor = Exception.class)
	@Transactional(rollbackFor = Exception.class)
	public ServerResponseEntity<Void> saveByUserIdAndSysType(UserRoleDTO userRoleDTO) {
		validateScope(userRoleDTO);
		touchScope(userRoleDTO);
		List<Long> roleIds = normalizedRoleIds(userRoleDTO.getRoleIds());
		if (roleIds.isEmpty()) return ServerResponseEntity.success();
		lockAndValidateRoles(roleIds, userRoleDTO);
		List<Long> current = userRoleMapper.getRoleIdsByScope(userRoleDTO.getUserId(), userRoleDTO.getSysType(), userRoleDTO.getTenantId());
		if (current != null && !current.isEmpty()) roleIds = roleIds.stream().filter(id -> !current.contains(id)).toList();
		if (roleIds.isEmpty()) return ServerResponseEntity.success();
		int changed = userRoleMapper.insertUserAndUserRole(userRoleDTO.getUserId(), roleIds);
		if (changed > 0) permissionsChanged(userRoleDTO.getUserId(), userRoleDTO.getSysType(), userRoleDTO.getTenantId());
		return ServerResponseEntity.success();
	}

	@Override
	@GlobalTransactional(rollbackFor = Exception.class)
	@Transactional(rollbackFor = Exception.class)
	public ServerResponseEntity<Void> updateByUserIdAndSysType(UserRoleDTO userRoleDTO) {
		validateScope(userRoleDTO);
		touchScope(userRoleDTO);
		List<Long> roleIds = normalizedRoleIds(userRoleDTO.getRoleIds());
		List<Long> current = userRoleMapper.getRoleIdsByScope(userRoleDTO.getUserId(), userRoleDTO.getSysType(), userRoleDTO.getTenantId());
		List<Long> currentRoles = current == null ? List.of() : current;
		List<Long> locks = new ArrayList<>(new LinkedHashSet<>(current == null ? List.of() : current));
		locks.addAll(roleIds);
		locks = locks.stream().distinct().sorted().toList();
		if (!locks.isEmpty()) lockAndValidateRoles(locks, userRoleDTO);
		adminRoleSafetyService.assertUserRoleReplacement(userRoleDTO, currentRoles, roleIds);
		int removed = currentRoles.isEmpty() ? 0 : userRoleMapper.deleteByUserIdAndScope(userRoleDTO.getUserId(),
				userRoleDTO.getSysType(), userRoleDTO.getTenantId(), currentRoles);
		int inserted = roleIds.isEmpty() ? 0 : userRoleMapper.insertUserAndUserRole(userRoleDTO.getUserId(), roleIds);
		if (removed + inserted > 0) permissionsChanged(userRoleDTO.getUserId(), userRoleDTO.getSysType(), userRoleDTO.getTenantId());
		return ServerResponseEntity.success();
	}

	@Override
	@GlobalTransactional(rollbackFor = Exception.class)
	@Transactional(rollbackFor = Exception.class)
	public ServerResponseEntity<Void> deleteByUserIdAndSysType(UserRoleDTO userRoleDTO) {
		validateScope(userRoleDTO);
		touchScope(userRoleDTO);
		List<Long> current = userRoleMapper.getRoleIdsByScope(userRoleDTO.getUserId(), userRoleDTO.getSysType(), userRoleDTO.getTenantId());
		adminRoleSafetyService.assertUserRoleReplacement(userRoleDTO,
				current == null ? List.of() : current, List.of());
		if (current != null && !current.isEmpty()) lockAndValidateRoles(current.stream().distinct().sorted().toList(), userRoleDTO);
		int removed = current == null || current.isEmpty() ? 0 : userRoleMapper.deleteByUserIdAndScope(userRoleDTO.getUserId(),
				userRoleDTO.getSysType(), userRoleDTO.getTenantId(), current);
		if (removed > 0) permissionsChanged(userRoleDTO.getUserId(), userRoleDTO.getSysType(), userRoleDTO.getTenantId());
		return ServerResponseEntity.success();
	}

	@Override
	public ServerResponseEntity<List<Long>> getRoleIds(Long userId, Integer sysType, Long tenantId) {
		if (!validScope(userId, sysType, tenantId)) throw ApiV1Exception.rejected("FORBIDDEN");
		return ServerResponseEntity.success(userRoleMapper.getRoleIdsByScope(userId, sysType, tenantId));
	}

	private void validateScope(UserRoleDTO dto) {
		if (dto == null || !validScope(dto.getUserId(), dto.getSysType(), dto.getTenantId()))
			throw ApiV1Exception.rejected("FORBIDDEN");
	}

	private boolean validScope(Long userId, Integer sysType, Long tenantId) {
		return userId != null && userId > 0 && ((Integer.valueOf(1).equals(sysType) && tenantId != null && tenantId > 0)
				|| (Integer.valueOf(2).equals(sysType) && tenantId == null));
	}

	private List<Long> normalizedRoleIds(List<Long> roleIds) {
		if (CollUtil.isEmpty(roleIds)) return List.of();
		if (roleIds.stream().anyMatch(id -> id == null || id <= 0)) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "roleIds", "角色ID必须为正整数");
		return roleIds.stream().distinct().sorted().toList();
	}

	private void lockAndValidateRoles(List<Long> ids, UserRoleDTO dto) {
		List<Long> locked = roleMapper.lockRolesInScope(ids, dto.getSysType(), dto.getTenantId());
		if (locked == null || locked.stream().distinct().count() != ids.size()) throw ApiV1Exception.rejected("FORBIDDEN");
	}

	private void permissionsChanged(Long userId, Integer sysType, Long tenantId) {
		permissionVersionMapper.increment(userId, sysType, tenantId);
		GlobalPermissionCacheInvalidation.afterCompletion(() -> menuPermissionService.clearUserPermissionsCache(userId, sysType));
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override public void afterCommit() { menuPermissionService.clearUserPermissionsCache(userId, sysType); }
			});
		} else {
			menuPermissionService.clearUserPermissionsCache(userId, sysType);
		}
	}

	private void touchScope(UserRoleDTO dto) {
		ServerResponseEntity<Void> response = accountFeignClient.touchAdminScope(dto.getSysType(), dto.getTenantId());
		if (response == null || !response.isSuccess()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
	}

}
