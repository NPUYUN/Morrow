package com.mall4j.cloud.rbac.service.impl;

import com.mall4j.cloud.api.rbac.bo.UriPermissionBO;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.common.cache.util.CacheManagerUtil;
import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.common.database.util.PageUtil;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.rbac.mapper.MenuPermissionMapper;
import com.mall4j.cloud.rbac.mapper.MenuMapper;
import com.mall4j.cloud.rbac.model.MenuPermission;
import com.mall4j.cloud.rbac.service.MenuPermissionService;
import com.mall4j.cloud.rbac.vo.MenuPermissionVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

/**
 * 菜单资源
 *
 * @author FrozenWatermelon
 * @date 2020-09-14 16:27:55
 */
@Service
public class MenuPermissionServiceImpl implements MenuPermissionService {

	@Autowired
	private MenuPermissionMapper menuPermissionMapper;

	@Autowired
	private MenuMapper menuMapper;

	@Autowired
	private CacheManagerUtil cacheManagerUtil;

	@Override
	public PageVO<MenuPermissionVO> page(PageDTO pageDTO,Integer sysType) {
		requirePlatformScope(sysType);
		return PageUtil.doPage(pageDTO, () -> menuPermissionMapper.list(sysType));
	}

	@Override
	public MenuPermissionVO getByMenuPermissionId(Long menuPermissionId, Integer sysType) {
		requirePlatformScope(sysType);
		return menuPermissionMapper.getByMenuPermissionId(menuPermissionId, sysType);
	}

	@Override
	@CacheEvict(cacheNames = CacheNames.URI_PERMISSION_KEY, key = "#menuPermission.bizType")
	public ServerResponseEntity<Void> save(MenuPermission menuPermission) {
		requirePlatformScope(menuPermission == null ? null : menuPermission.getBizType());
		if (!menuInScope(menuPermission)) throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");

		MenuPermission dbMenuPermission = menuPermissionMapper.getByPermission(menuPermission.getPermission(), AuthUserContext.get().getSysType());
		if (dbMenuPermission != null) {
			return ServerResponseEntity.showFailMsg("权限编码已存在，请勿重复添加");
		}
		menuPermissionMapper.save(menuPermission);
		return ServerResponseEntity.success();
	}

	@Override
	@CacheEvict(cacheNames = CacheNames.URI_PERMISSION_KEY, key = "#menuPermission.bizType")
	public ServerResponseEntity<Void> update(MenuPermission menuPermission) {
		requirePlatformScope(menuPermission == null ? null : menuPermission.getBizType());
		if (!menuInScope(menuPermission)
				|| menuPermissionMapper.getByMenuPermissionId(menuPermission.getMenuPermissionId(), menuPermission.getBizType()) == null)
			throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");
		MenuPermission dbMenuPermission = menuPermissionMapper.getByPermission(menuPermission.getPermission(),AuthUserContext.get().getSysType());
		if (dbMenuPermission != null && !Objects.equals(menuPermission.getMenuPermissionId(), dbMenuPermission.getMenuPermissionId())) {
			return ServerResponseEntity.showFailMsg("权限编码已存在，请勿重复添加");
		}
		if (menuPermissionMapper.update(menuPermission) != 1)
			throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");
		return ServerResponseEntity.success();
	}

	private boolean menuInScope(MenuPermission permission) {
		return permission != null && permission.getMenuId() != null && permission.getBizType() != null
				&& menuMapper.countByIdsInScope(List.of(permission.getMenuId()), permission.getBizType()) == 1;
	}

	@Override
	@CacheEvict(cacheNames = CacheNames.URI_PERMISSION_KEY, key = "#sysType")
	public void deleteById(Long menuPermissionId, Integer sysType) {
		requirePlatformScope(sysType);
		if (menuPermissionMapper.deleteById(menuPermissionId,sysType) != 1)
			throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");
	}

	@Override
	@Caching(evict = {
			@CacheEvict(cacheNames = CacheNames.USER_PERMISSIONS_KEY, allEntries = true),
			@CacheEvict(cacheNames = CacheNames.MENU_ID_LIST_KEY, allEntries = true)
	})
	public void clearUserPermissionsCache(Long userId, Integer sysType) {
	}

	@Override
	public List<String> listUserPermissions(Long userId, Integer sysType, Long tenantId, boolean isAdmin) {
		// AT branches can be globally rolled back after a local commit. Never make
		// an authorization decision from a grant cached during that interval.
		return isAdmin ? menuPermissionMapper.listAllPermissionBySysType(sysType)
				: menuPermissionMapper.listPermissionByUserIdAndSysType(userId, sysType, tenantId);
	}

	@Override
	@Cacheable(cacheNames = CacheNames.URI_PERMISSION_KEY, key = "#sysType")
	public List<UriPermissionBO> listUriPermissionInfo(Integer sysType) {
		return menuPermissionMapper.listUriPermissionInfo(sysType);
	}

    @Override
    public List<MenuPermissionVO> listByMenuId(Long menuId, Integer sysType) {
		requireManagementScope(sysType);
        return  menuPermissionMapper.listByMenuId(menuId, sysType);
    }

	private void requirePlatformScope(Integer sysType) {
		UserInfoInTokenBO identity = AuthUserContext.get();
		if (identity == null || !Integer.valueOf(2).equals(identity.getSysType())
				|| identity.getTenantId() != null && identity.getTenantId() != 0L
				|| !Integer.valueOf(2).equals(sysType))
			throw ApiV1Exception.rejected("FORBIDDEN");
	}

	private void requireManagementScope(Integer sysType) {
		UserInfoInTokenBO identity = AuthUserContext.get();
		if (identity == null || identity.getUserId() == null
				|| !Objects.equals(identity.getSysType(), sysType)
				|| (!Integer.valueOf(1).equals(sysType) && !Integer.valueOf(2).equals(sysType))
				|| Integer.valueOf(1).equals(sysType) && (identity.getTenantId() == null || identity.getTenantId() <= 0)
				|| Integer.valueOf(2).equals(sysType) && identity.getTenantId() != null && identity.getTenantId() != 0L)
			throw ApiV1Exception.rejected("FORBIDDEN");
	}

    /**
	 * 获取某个类型用户的所有权限列表（有缓存）
	 * @param sysType 系统类型
	 * @return 权限列表
	 */
	@Cacheable(cacheNames = CacheNames.PERMISSIONS_KEY, key = "#sysType")
	public List<String> listAllPermission(Integer sysType) {
		return menuPermissionMapper.listAllPermissionBySysType(sysType);
	}

	/**
	 * 获取某个类型用户的所有权限列表（有缓存）
	 * @param sysType 系统类型
	 * @return 权限列表
	 */
	@Cacheable(cacheNames = CacheNames.USER_PERMISSIONS_KEY, key = "#sysType + ':' + #tenantId + ':' + #userId")
	public List<String> listPermissionByUserIdAndSysType(Long userId, Integer sysType, Long tenantId) {
		return menuPermissionMapper.listPermissionByUserIdAndSysType(userId, sysType, tenantId);
	}

}
