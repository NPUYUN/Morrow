package com.mall4j.cloud.rbac.service.impl;

import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.rbac.mapper.MenuMapper;
import com.mall4j.cloud.rbac.model.Menu;
import com.mall4j.cloud.rbac.service.MenuService;
import com.mall4j.cloud.rbac.vo.MenuSimpleVO;
import com.mall4j.cloud.rbac.vo.MenuVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 菜单管理
 *
 * @author FrozenWatermelon
 * @date 2020-09-14 16:27:55
 */
@Service
public class MenuServiceImpl implements MenuService {

	@Autowired
	private MenuMapper menuMapper;

	@Override
	public MenuVO getByMenuId(Long menuId, Integer sysType) {
		requirePlatformScope(sysType);
		return menuMapper.getByMenuId(menuId, sysType);
	}

	@Override
	@CacheEvict(cacheNames = CacheNames.MENU_LIST_KEY, key = "#menu.bizType")
	public void save(Menu menu) {
		validateParentScope(menu);
		menuMapper.save(menu);
	}

	@Override
	@CacheEvict(cacheNames = CacheNames.MENU_LIST_KEY, key = "#menu.bizType")
	public void update(Menu menu) {
		validateParentScope(menu);
		if (menuMapper.update(menu) != 1) throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");
	}

	@Override
	@CacheEvict(cacheNames = CacheNames.MENU_LIST_KEY, key = "#sysType")
	public void deleteById(Long menuId, Integer sysType) {
		requirePlatformScope(sysType);
		if (menuMapper.deleteById(menuId,sysType) != 1) throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");
	}

	@Override
	@Cacheable(cacheNames = CacheNames.MENU_LIST_KEY, key = "#sysType")
	public List<Menu> listBySysType(Integer sysType) {
		requireManagementScope(sysType);
		return menuMapper.listBySysType(sysType);
	}

    @Override
    public List<MenuSimpleVO> listWithPermissions(Integer sysType) {
		requireManagementScope(sysType);
        return menuMapper.listWithPermissions(sysType);
    }

	@Override
	@Cacheable(cacheNames = CacheNames.MENU_ID_LIST_KEY, key = "#sysType + ':' + #tenantId + ':' + #userId")
	public List<Long> listMenuIds(Long userId, Integer sysType, Long tenantId) {
		UserInfoInTokenBO identity = AuthUserContext.get();
		if (identity == null || !java.util.Objects.equals(identity.getUserId(), userId)
				|| !java.util.Objects.equals(identity.getSysType(), sysType)
				|| !java.util.Objects.equals(identity.getTenantId(), tenantId))
			throw ApiV1Exception.rejected("FORBIDDEN");
		requireManagementScope(sysType);
		return menuMapper.listMenuIds(userId, sysType, tenantId);
	}

	private void validateParentScope(Menu menu) {
		UserInfoInTokenBO identity = AuthUserContext.get();
		if (identity == null || !Integer.valueOf(2).equals(identity.getSysType())
				|| identity.getTenantId() != null && identity.getTenantId() != 0L)
			throw ApiV1Exception.rejected("FORBIDDEN");
		if (menu == null || !Integer.valueOf(2).equals(menu.getBizType()))
			throw ApiV1Exception.rejected("FORBIDDEN");
		if (menu.getParentId() != null && menu.getParentId() != 0
				&& menuMapper.countByIdsInScope(java.util.List.of(menu.getParentId()), menu.getBizType()) != 1) {
			throw ApiV1Exception.rejected("NOT_FOUND");
		}
	}

	private void requirePlatformScope(Integer sysType) {
		UserInfoInTokenBO identity = AuthUserContext.get();
		if (identity == null || !Integer.valueOf(2).equals(identity.getSysType())
				|| identity.getTenantId() != null && identity.getTenantId() != 0L
				|| sysType != null && !Integer.valueOf(2).equals(sysType))
			throw ApiV1Exception.rejected("FORBIDDEN");
	}

	private void requireManagementScope(Integer sysType) {
		UserInfoInTokenBO identity = AuthUserContext.get();
		if (identity == null || identity.getUserId() == null || !java.util.Objects.equals(identity.getSysType(), sysType)
				|| (!Integer.valueOf(1).equals(sysType) && !Integer.valueOf(2).equals(sysType))
				|| Integer.valueOf(1).equals(sysType) && (identity.getTenantId() == null || identity.getTenantId() <= 0)
				|| Integer.valueOf(2).equals(sysType) && identity.getTenantId() != null && identity.getTenantId() != 0L)
			throw ApiV1Exception.rejected("FORBIDDEN");
	}

}
