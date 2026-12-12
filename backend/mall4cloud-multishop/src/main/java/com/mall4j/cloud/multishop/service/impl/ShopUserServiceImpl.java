package com.mall4j.cloud.multishop.service.impl;

import cn.hutool.core.collection.CollUtil;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.auth.dto.AuthAccountDTO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.rbac.dto.UserRoleDTO;
import com.mall4j.cloud.api.rbac.feign.UserRoleFeignClient;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.api.rbac.dto.ClearUserPermissionsCacheDTO;
import com.mall4j.cloud.api.rbac.util.GlobalPermissionCacheInvalidation;
import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.common.database.util.PageUtil;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.multishop.mapper.ShopUserMapper;
import com.mall4j.cloud.multishop.model.ShopUser;
import com.mall4j.cloud.multishop.service.ShopUserService;
import com.mall4j.cloud.multishop.vo.ShopUserVO;
import io.seata.spring.annotation.GlobalTransactional;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * @author FrozenWatermelon
 * @date 2020/09/03
 */
@Service
public class ShopUserServiceImpl implements ShopUserService {

	@Resource
	private ShopUserMapper shopUserMapper;
	@Autowired
	private AccountFeignClient accountFeignClient;
	@Autowired
	private UserRoleFeignClient userRoleFeignClient;
	@Autowired
	private PermissionFeignClient permissionFeignClient;
	@Autowired
	private SegmentFeignClient segmentFeignClient;

	@Override
	public PageVO<ShopUserVO> pageByShopId(PageDTO pageDTO, Long shopId, String nickName) {
		return PageUtil.doPage(pageDTO, () -> shopUserMapper.listByShopId(shopId, nickName));
	}

	@Override
	public ShopUserVO getByUserId(Long userId, Long shopId) {
		ShopUserVO shopUser = shopUserMapper.getByUserId(userId, shopId);
		if (shopUser == null) return null;
		ServerResponseEntity<List<Long>> roleIds = userRoleFeignClient.getRoleIds(shopUser.getShopUserId(),
				SysTypeEnum.MULTISHOP.value(), shopUser.getShopId());
		if (roleIds == null || !roleIds.isSuccess() || roleIds.getData() == null) {
			throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
		}
		shopUser.setRoleIds(roleIds.getData());
		return shopUser;
	}

	@Override
	@GlobalTransactional(rollbackFor = Exception.class)
	@Transactional(rollbackFor = Exception.class)
    public void save(ShopUser shopUser, List<Long> roleIds) {
		if (shopUser.getStatus() == null) shopUser.setStatus(1);
		try { shopUserMapper.save(shopUser); }
        catch (org.springframework.dao.DuplicateKeyException ex) { throw com.mall4j.cloud.common.exception.ApiV1Exception.fieldError("RESOURCE_CONFLICT", "code", "员工编号已存在"); }
        shopUserMapper.audit(shopUser.getShopUserId(), AuthUserContext.get().getUserId(), "CREATE", 1);
        shopUserMapper.auditProjection(shopUser.getShopUserId(), AuthUserContext.get().getUserId(), "CREATE", 1, AuthUserContext.get().getTenantId());
		registerGlobalPermissionInvalidation(shopUser.getShopUserId());
		if (CollUtil.isEmpty(roleIds)) {
			return;
		}
		UserRoleDTO userRoleDTO = new UserRoleDTO();
		userRoleDTO.setRoleIds(roleIds);
		userRoleDTO.setUserId(shopUser.getShopUserId());
		userRoleDTO.setSysType(SysTypeEnum.MULTISHOP.value());
		userRoleDTO.setTenantId(AuthUserContext.get().getTenantId());
		ensureSuccess(userRoleFeignClient.saveByUserIdAndSysType(userRoleDTO));
	}

	@Override
	@GlobalTransactional(rollbackFor = Exception.class)
	@Transactional(rollbackFor = Exception.class)
	public void update(ShopUser shopUser, List<Long> roleIds) {
		Long shopId = AuthUserContext.get().getTenantId();
		ShopUserVO previous = shopUserMapper.lockByUserId(shopUser.getShopUserId(), shopId);
		if (previous == null) throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");
        if (shopUser.getVersion() == null || !java.util.Objects.equals(previous.getVersion(), shopUser.getVersion())) throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("VERSION_CONFLICT");
		registerGlobalPermissionInvalidation(shopUser.getShopUserId());
		UserRoleDTO userRoleDTO = new UserRoleDTO();
		userRoleDTO.setRoleIds(roleIds);
		userRoleDTO.setUserId(shopUser.getShopUserId());
		userRoleDTO.setSysType(SysTypeEnum.MULTISHOP.value());
		userRoleDTO.setTenantId(shopId);
		try { shopUserMapper.update(shopUser); }
        catch (org.springframework.dao.DuplicateKeyException ex) { throw com.mall4j.cloud.common.exception.ApiV1Exception.fieldError("RESOURCE_CONFLICT", "code", "员工编号已存在"); }
        shopUserMapper.audit(shopUser.getShopUserId(), AuthUserContext.get().getUserId(), "UPDATE", previous.getVersion()+1);
        shopUserMapper.auditProjection(shopUser.getShopUserId(), AuthUserContext.get().getUserId(), "UPDATE", previous.getVersion()+1, AuthUserContext.get().getTenantId());
		// Role RPCs authenticate the current access token. Finish them before an
		// Auth status change revokes that token, including self-disable requests.
		ensureSuccess(userRoleFeignClient.updateByUserIdAndSysType(userRoleDTO));
		if (shopUser.getStatus() != null && !java.util.Objects.equals(previous.getStatus(), shopUser.getStatus())
				&& java.util.Objects.equals(previous.getHasAccount(), 1)) {
			AuthAccountDTO authAccountDTO = new AuthAccountDTO();
			authAccountDTO.setUserId(shopUser.getShopUserId());
			authAccountDTO.setSysType(SysTypeEnum.MULTISHOP.value());
			authAccountDTO.setTenantId(shopId);
			authAccountDTO.setStatus(shopUser.getStatus());
			ensureSuccess(accountFeignClient.updateAuthAccountStatus(authAccountDTO));
		}
	}

	@Override
	@GlobalTransactional(rollbackFor = Exception.class)
	@Transactional(rollbackFor = Exception.class)
	public void deleteById(Long shopUserId) { deleteById(shopUserId, null); }

    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public void deleteById(Long shopUserId, Integer version) {
		UserInfoInTokenBO userInfoInTokenBO = AuthUserContext.get();
		UserRoleDTO userRoleDTO = new UserRoleDTO();
		userRoleDTO.setUserId(shopUserId);
		userRoleDTO.setRoleIds(List.of());
		userRoleDTO.setSysType(SysTypeEnum.MULTISHOP.value());
		userRoleDTO.setTenantId(userInfoInTokenBO.getTenantId());
		AuthAccountDTO authAccountDTO = new AuthAccountDTO();
		authAccountDTO.setUserId(shopUserId);
		authAccountDTO.setSysType(SysTypeEnum.MULTISHOP.value());
		authAccountDTO.setTenantId(userInfoInTokenBO.getTenantId());
		ShopUserVO existing = shopUserMapper.lockByUserId(shopUserId, userInfoInTokenBO.getTenantId());
		if (existing == null) {
			throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");
		}
		if (version != null && !java.util.Objects.equals(existing.getVersion(), version)) throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("VERSION_CONFLICT");
        registerGlobalPermissionInvalidation(shopUserId);
		ensureSuccess(userRoleFeignClient.deleteByUserIdAndSysType(userRoleDTO));
		if (java.util.Objects.equals(existing.getHasAccount(), 1)) {
			ensureSuccess(accountFeignClient.deleteByUserIdAndSysType(authAccountDTO));
		}
		shopUserMapper.deleteById(shopUserId, userInfoInTokenBO.getTenantId());
        shopUserMapper.audit(shopUserId, AuthUserContext.get().getUserId(), "DELETE", existing.getVersion());
        shopUserMapper.auditProjection(shopUserId, AuthUserContext.get().getUserId(), "DELETE", existing.getVersion(), AuthUserContext.get().getTenantId());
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
			request.setUserId(userId); request.setSysType(SysTypeEnum.MULTISHOP.value());
			ensureSuccess(permissionFeignClient.clearUserPermissionsCache(request));
		});
	}

    @Override
    public Long getUserIdByShopId(Long shopId) {
        return shopUserMapper.getUserIdByShopId(shopId);
    }

	@Override
	public ShopUserVO getShopAdminUser(Long shopId) {
		return shopUserMapper.getShopAdminUser(shopId);
	}

}
