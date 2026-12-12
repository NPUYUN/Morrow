package com.mall4j.cloud.platform.service.impl;

import com.mall4j.cloud.common.security.AuthUserContext;

import com.mall4j.cloud.platform.model.SysUser;
import com.mall4j.cloud.platform.vo.SysUserVO;
import jakarta.annotation.Resource;
import org.springframework.cache.annotation.Cacheable;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.auth.dto.AuthAccountDTO;
import com.mall4j.cloud.api.rbac.dto.UserRoleDTO;
import com.mall4j.cloud.api.rbac.feign.UserRoleFeignClient;
import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.common.database.util.PageUtil;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.platform.mapper.SysUserMapper;
import com.mall4j.cloud.platform.service.SysUserService;
import com.mall4j.cloud.platform.vo.SysUserSimpleVO;
import io.seata.spring.annotation.GlobalTransactional;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.api.rbac.dto.ClearUserPermissionsCacheDTO;
import com.mall4j.cloud.api.rbac.util.GlobalPermissionCacheInvalidation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * @author lhd
 * @date 2020/12/22
 */
@Service
public class SysUserServiceImpl implements SysUserService {

	@Resource
	private SysUserMapper sysUserMapper;
	@Autowired
	private AccountFeignClient accountFeignClient;
	@Autowired
	private UserRoleFeignClient userRoleFeignClient;
	@Autowired
	private PermissionFeignClient permissionFeignClient;



	@Override
	@Cacheable(cacheNames = CacheNames.PLATFORM_SIMPLE_INFO_KEY, key = "#userId")
	public SysUserSimpleVO getSimpleByUserId(Long userId) {
		return sysUserMapper.getSimpleByUserId(userId);
	}

	@Override
	public PageVO<SysUserVO> pageByShopId(PageDTO pageDTO, Long shopId, String nickName) {
		return PageUtil.doPage(pageDTO, () -> sysUserMapper.listByShopId(shopId, nickName));
	}

	@Override
	public SysUserVO getByUserId(Long userId) {
		SysUserVO sysUser = sysUserMapper.getByUserId(userId);
		if (sysUser == null) throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");
		ServerResponseEntity<List<Long>> roleIds = userRoleFeignClient.getRoleIds(sysUser.getSysUserId(),
				SysTypeEnum.PLATFORM.value(), null);
		if (roleIds == null || !roleIds.isSuccess() || roleIds.getData() == null) {
			throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
		}
		sysUser.setRoleIds(roleIds.getData());
		return sysUser;
	}

    @Override
	@GlobalTransactional(rollbackFor = Exception.class)
	@Transactional(rollbackFor = Exception.class)
    public void save(SysUser sysUser, List<Long> roleIds) {
		if (sysUser.getStatus() == null) sysUser.setStatus(1);
		UserRoleDTO userRoleDTO = new UserRoleDTO();
		userRoleDTO.setRoleIds(roleIds);
		try { sysUserMapper.save(sysUser); }
        catch (org.springframework.dao.DuplicateKeyException ex) { throw com.mall4j.cloud.common.exception.ApiV1Exception.fieldError("RESOURCE_CONFLICT", "code", "员工编号已存在"); }
        sysUserMapper.audit(sysUser.getSysUserId(), AuthUserContext.get().getUserId(), "CREATE", 1);
        sysUserMapper.auditProjection(sysUser.getSysUserId(), AuthUserContext.get().getUserId(), "CREATE", 1, 0L);
		registerGlobalPermissionInvalidation(sysUser.getSysUserId());
		userRoleDTO.setUserId(sysUser.getSysUserId());
		userRoleDTO.setSysType(SysTypeEnum.PLATFORM.value());
		userRoleDTO.setTenantId(null);
		ensureSuccess(userRoleFeignClient.saveByUserIdAndSysType(userRoleDTO));
	}

	@Override
	@GlobalTransactional(rollbackFor = Exception.class)
	@Transactional(rollbackFor = Exception.class)
	@CacheEvict(cacheNames = CacheNames.PLATFORM_SIMPLE_INFO_KEY, key = "#sysUser.sysUserId")
	public void update(SysUser sysUser, List<Long> roleIds) {
		SysUserVO previous = sysUserMapper.lockByUserId(sysUser.getSysUserId());
		if (previous == null) throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");
        if (sysUser.getVersion() == null || !java.util.Objects.equals(previous.getVersion(), sysUser.getVersion())) throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("VERSION_CONFLICT");
		registerGlobalPermissionInvalidation(sysUser.getSysUserId());
		UserRoleDTO userRoleDTO = new UserRoleDTO();
		userRoleDTO.setRoleIds(roleIds);
		userRoleDTO.setUserId(sysUser.getSysUserId());
		userRoleDTO.setSysType(SysTypeEnum.PLATFORM.value());
		userRoleDTO.setTenantId(null);
		try { sysUserMapper.update(sysUser); }
        catch (org.springframework.dao.DuplicateKeyException ex) { throw com.mall4j.cloud.common.exception.ApiV1Exception.fieldError("RESOURCE_CONFLICT", "code", "员工编号已存在"); }
        sysUserMapper.audit(sysUser.getSysUserId(), AuthUserContext.get().getUserId(), "UPDATE", previous.getVersion()+1);
        sysUserMapper.auditProjection(sysUser.getSysUserId(), AuthUserContext.get().getUserId(), "UPDATE", previous.getVersion()+1, 0L);
		// Complete authenticated role RPCs before Auth can revoke the actor's
		// own token. Both operations remain in the same global transaction.
		ensureSuccess(userRoleFeignClient.updateByUserIdAndSysType(userRoleDTO));
		if (sysUser.getStatus() != null && !java.util.Objects.equals(previous.getStatus(), sysUser.getStatus())
				&& java.util.Objects.equals(previous.getHasAccount(), 1)) {
			AuthAccountDTO authAccountDTO = new AuthAccountDTO();
			authAccountDTO.setUserId(sysUser.getSysUserId()); authAccountDTO.setSysType(SysTypeEnum.PLATFORM.value());
			authAccountDTO.setTenantId(null); authAccountDTO.setStatus(sysUser.getStatus());
			ensureSuccess(accountFeignClient.updateAuthAccountStatus(authAccountDTO));
		}
	}

	@Override
	@GlobalTransactional(rollbackFor = Exception.class)
	@Transactional(rollbackFor = Exception.class)
	@CacheEvict(cacheNames = CacheNames.PLATFORM_SIMPLE_INFO_KEY, key = "#sysUserId")
	public void deleteById(Long sysUserId) { deleteById(sysUserId, null); }

    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public void deleteById(Long sysUserId, Integer version) {
		SysUserVO existing = sysUserMapper.lockByUserId(sysUserId);
		if (existing == null) throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");
		if (version != null && !java.util.Objects.equals(existing.getVersion(), version)) throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("VERSION_CONFLICT");
        registerGlobalPermissionInvalidation(sysUserId);
		AuthAccountDTO authAccountDTO = new AuthAccountDTO();
		authAccountDTO.setUserId(sysUserId);
		authAccountDTO.setSysType(SysTypeEnum.PLATFORM.value());
		authAccountDTO.setTenantId(null);
		UserRoleDTO userRoleDTO = new UserRoleDTO();
		userRoleDTO.setUserId(sysUserId);
		userRoleDTO.setRoleIds(List.of());
		userRoleDTO.setSysType(SysTypeEnum.PLATFORM.value());
		userRoleDTO.setTenantId(null);
		ensureSuccess(userRoleFeignClient.deleteByUserIdAndSysType(userRoleDTO));
		if (java.util.Objects.equals(existing.getHasAccount(), 1)) ensureSuccess(accountFeignClient.deleteByUserIdAndSysType(authAccountDTO));
		sysUserMapper.deleteById(sysUserId);
        sysUserMapper.audit(sysUserId, AuthUserContext.get().getUserId(), "DELETE", existing.getVersion());
        sysUserMapper.auditProjection(sysUserId, AuthUserContext.get().getUserId(), "DELETE", existing.getVersion(), 0L);
	}

	private void ensureSuccess(ServerResponseEntity<?> response) {
		if (response == null || !response.isSuccess()) {
			String code = response == null ? "SERVICE_UNAVAILABLE" : response.getCode();
			throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected(
					code == null || code.isBlank() ? "SERVICE_UNAVAILABLE" : code);
		}
	}

	private void registerGlobalPermissionInvalidation(Long userId) {
		GlobalPermissionCacheInvalidation.afterCompletion(() -> {
			ClearUserPermissionsCacheDTO request = new ClearUserPermissionsCacheDTO();
			request.setUserId(userId); request.setSysType(SysTypeEnum.PLATFORM.value());
			ensureSuccess(permissionFeignClient.clearUserPermissionsCache(request));
		});
	}

}
