package com.mall4j.cloud.rbac.feign;

import com.mall4j.cloud.api.rbac.bo.UriPermissionBO;
import com.mall4j.cloud.api.rbac.dto.ClearUserPermissionsCacheDTO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.util.BooleanUtil;
import com.mall4j.cloud.rbac.service.MenuPermissionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

/**
 * @author FrozenWatermelon
 * @date 2020/7/15
 */
@RestController
public class PermissionFeignController implements PermissionFeignClient {

	private static final Logger logger = LoggerFactory.getLogger(PermissionFeignController.class);

	@Autowired
	private MenuPermissionService menuPermissionService;

	@Override
	public ServerResponseEntity<Boolean> checkPermission(@RequestParam("userId") Long userId,
			@RequestParam("sysType") Integer sysType, @RequestParam("uri") String uri,
			@RequestParam("isAdmin") Integer isAdmin, @RequestParam(value = "tenantId", required = false) Long tenantId,
			@RequestParam("method") Integer method) {
		boolean platformManagement = isPlatformManagementUri(uri);
		if (platformManagement && !Integer.valueOf(2).equals(sysType)) {
			return forbidden();
		}
		// This endpoint reads only the authenticated platform user's own profile.
		// Other staff/account/configuration reads need an explicit resource grant.
		if (Integer.valueOf(2).equals(sysType) && Integer.valueOf(1).equals(method)
				&& ("/sys_user/info".equals(uri) || "/mall4cloud_platform/sys_user/info".equals(uri))) {
			return ServerResponseEntity.success(Boolean.TRUE);
		}
		// Platform roles are global (tenant_id IS NULL); merchant permissions always
		// require a concrete shop, including legacy routes without a URI mapping.
		if (Integer.valueOf(1).equals(sysType) && (tenantId == null || tenantId <= 0)) {
			return forbidden();
		}
		// 目前该用户拥有的权限
		List<String> userPermissions = menuPermissionService.listUserPermissions(userId,
				sysType, tenantId, BooleanUtil.isTrue(isAdmin));

		// uri,方法对应的权限 map
		List<UriPermissionBO> uriPermissions = menuPermissionService.listUriPermissionInfo(sysType);

		AntPathMatcher pathMatcher = new AntPathMatcher();

		// 看看该uri对应需要什么权限
		for (UriPermissionBO uriPermission : uriPermissions) {
			// uri + 请求方式匹配
			if (pathMatcher.match(uriPermission.getUri(), uri) && Objects.equals(uriPermission.getMethod(), method)) {
				// uri 用户有这个权限
				if (userPermissions.contains(uriPermission.getPermission())) {
					return ServerResponseEntity.success(Boolean.TRUE);
				}
				else {
					return forbidden();
				}
			}
		}

		// Sensitive management families are closed until a URI and method have an explicit grant.
		if (isProductManagementUri(uri) || platformManagement) {
			return forbidden();
		}
		return ServerResponseEntity.success(Boolean.TRUE);
	}

	private boolean isPlatformManagementUri(String uri) {
		return uri.matches("^(/[^/]+)*/(sys_user|sys_config)(/.*)?$");
	}

	private boolean isProductManagementUri(String uri) {
		return uri.matches("^(/[^/]+)*/admin/(sku_stock_lock|spu|category|attr|brand)(/.*)?$")
				|| uri.matches("^(/[^/]+)*/platform/brand(/.*)?$")
				|| uri.matches("^(/[^/]+)*/m/inventory(/.*)?$");
	}

	private ServerResponseEntity<Boolean> forbidden() {
		ServerResponseEntity<Boolean> response = new ServerResponseEntity<>();
		response.setCode("FORBIDDEN");
		response.setMsg("当前账号无权访问该资源");
		return response;
	}

	@Override
	public ServerResponseEntity<Void> clearUserPermissionsCache(ClearUserPermissionsCacheDTO clearUserPermissionsCacheDTO) {
		menuPermissionService.clearUserPermissionsCache(clearUserPermissionsCacheDTO.getUserId(), clearUserPermissionsCacheDTO.getSysType());
		return ServerResponseEntity.success();
	}

}
