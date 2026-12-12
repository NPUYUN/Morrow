package com.mall4j.cloud.rbac.controller;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.common.util.BooleanUtil;
import com.mall4j.cloud.rbac.model.Menu;
import com.mall4j.cloud.rbac.service.MenuService;
import com.mall4j.cloud.rbac.service.ManagementMenuService;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.rbac.service.MenuPermissionService;
import com.mall4j.cloud.rbac.vo.MenuSimpleVO;
import com.mall4j.cloud.rbac.vo.RouteMetaVO;
import com.mall4j.cloud.rbac.vo.RouteVO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * @author FrozenWatermelon
 * @date 2020/08/06
 */
@RequestMapping(value = "/menu")
@RestController
@Tag(name = "菜单接口")
public class MenuController {

	@Autowired
	private MenuService menuService;

	@Autowired
	private MenuPermissionService menuPermissionService;

	@Autowired
	private ManagementMenuService managementMenus;


	@GetMapping(value = "/route")
	@Operation(summary = "路由菜单" , description = "获取当前登陆用户可用的路由菜单列表")
	public ServerResponseEntity<List<RouteVO>> route(Integer sysType) {
		UserInfoInTokenBO identity = AuthUserContext.get();
		if (identity == null || identity.getUserId() == null
				|| (!Objects.equals(identity.getSysType(), 1) && !Objects.equals(identity.getSysType(), 2))
				|| (sysType != null && !Objects.equals(sysType, identity.getSysType()))) {
			throw ApiV1Exception.rejected("FORBIDDEN");
		}
		sysType = identity.getSysType();
		List<String> permissions = menuPermissionService.listUserPermissions(identity.getUserId(), sysType,
				identity.getTenantId(), BooleanUtil.isTrue(identity.getIsAdmin()));
		List<Menu> menus = menuService.listBySysType(sysType).stream()
				.filter(menu -> menu.getPermission() == null || menu.getPermission().isBlank()
						|| (permissions != null && permissions.contains(menu.getPermission())))
				.toList();

		List<RouteVO> routes = new ArrayList<>(menus.size());

		for (Menu menu : menus) {
			RouteVO route = new RouteVO();
			route.setAlwaysShow(BooleanUtil.isTrue(menu.getAlwaysShow()));
			route.setComponent(menu.getComponent());
			route.setHidden(BooleanUtil.isTrue(menu.getHidden()));
			route.setName(menu.getName());
			route.setPath(menu.getPath());
			route.setRedirect(menu.getRedirect());
			route.setId(menu.getMenuId());
			route.setParentId(menu.getParentId());
			route.setSeq(menu.getSeq());

			RouteMetaVO meta = new RouteMetaVO();
			meta.setActiveMenu(menu.getActiveMenu());
			meta.setAffix(BooleanUtil.isTrue(menu.getAffix()));
			meta.setBreadcrumb(BooleanUtil.isTrue(menu.getBreadcrumb()));
			meta.setIcon(menu.getIcon());
			meta.setNoCache(BooleanUtil.isTrue(menu.getNoCache()));
			meta.setTitle(menu.getTitle());
			// 对于前端来说角色就是权限
			meta.setRoles(Collections.singletonList(menu.getPermission()));

			route.setMeta(meta);
			routes.add(route);
		}
		return ServerResponseEntity.success(routes);
	}

	@GetMapping
	@Operation(summary = "获取菜单管理" , description = "根据menuId获取菜单管理")
	public ServerResponseEntity<ManagementMenuService.View> getByMenuId(@RequestParam Long menuId,
			@RequestParam(required = false) Integer sysType) {
		return ServerResponseEntity.success(managementMenus.get(menuId, sysType));
	}

	@GetMapping("/page")
	public ServerResponseEntity<PageVO<ManagementMenuService.View>> page(
			@RequestParam(required = false) Integer sysType,
			@RequestParam(defaultValue = "1") int pageNum,
			@RequestParam(defaultValue = "20") int pageSize,
			@RequestParam(required = false) String keyword,
			@RequestParam(required = false) String title) {
		return ServerResponseEntity.success(managementMenus.page(sysType, pageNum, pageSize, keyword == null ? title : keyword));
	}

	@PostMapping
	@Operation(summary = "保存菜单管理" , description = "保存菜单管理")
	public ServerResponseEntity<Void> save(@RequestBody ManagementMenuService.Input menuDTO) {
		managementMenus.save(menuDTO, false);
		return ServerResponseEntity.success();
	}

	@PutMapping
	@Operation(summary = "更新菜单管理" , description = "更新菜单管理")
	public ServerResponseEntity<Void> update(@RequestBody ManagementMenuService.Input menuDTO) {
		managementMenus.save(menuDTO, true);
		return ServerResponseEntity.success();
	}

	@DeleteMapping
	@Operation(summary = "删除菜单管理" , description = "根据菜单管理id删除菜单管理")
	public ServerResponseEntity<Void> delete(@RequestParam("menuId") Long menuId,
			@RequestParam(required = false) Integer sysType, @RequestParam Integer version) {
		managementMenus.delete(menuId, sysType, version);
		return ServerResponseEntity.success();
	}

	@GetMapping(value = "/list_with_permissions")
	@Operation(summary = "菜单列表和按钮列表" , description = "根据系统类型获取该系统的菜单列表 + 菜单下的权限列表")
	public ServerResponseEntity<List<MenuSimpleVO>> listWithPermissions() {
		UserInfoInTokenBO userInfoInTokenBO = AuthUserContext.get();
		if (userInfoInTokenBO == null || (userInfoInTokenBO.getSysType() != 1 && userInfoInTokenBO.getSysType() != 2))
			throw ApiV1Exception.rejected("FORBIDDEN");
		List<MenuSimpleVO> menuList = menuService.listWithPermissions(userInfoInTokenBO.getSysType());
		return ServerResponseEntity.success(menuList);
	}

	@GetMapping(value = "/list_menu_ids")
	@Operation(summary = "获取当前用户可见的菜单ids" , description = "获取当前用户可见的菜单id")
	public ServerResponseEntity<List<Long>> listMenuIds() {
		UserInfoInTokenBO userInfoInTokenBO = AuthUserContext.get();
		if (userInfoInTokenBO == null || userInfoInTokenBO.getUserId() == null
				|| (!Objects.equals(userInfoInTokenBO.getSysType(), 1) && !Objects.equals(userInfoInTokenBO.getSysType(), 2)))
			throw ApiV1Exception.rejected("FORBIDDEN");
		if (Objects.equals(userInfoInTokenBO.getSysType(), 1)
				&& (userInfoInTokenBO.getTenantId() == null || userInfoInTokenBO.getTenantId() <= 0))
			throw ApiV1Exception.rejected("FORBIDDEN");
		if (Objects.equals(userInfoInTokenBO.getSysType(), 2)
				&& userInfoInTokenBO.getTenantId() != null && userInfoInTokenBO.getTenantId() != 0L)
			throw ApiV1Exception.rejected("FORBIDDEN");
		List<Long> menuList = menuService.listMenuIds(userInfoInTokenBO.getUserId(), userInfoInTokenBO.getSysType(),
				userInfoInTokenBO.getTenantId());
		return ServerResponseEntity.success(menuList);
	}
}
