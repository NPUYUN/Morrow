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
		if (userPermissions == null) userPermissions = List.of();

		// Role routes have different read/list/write/delete grants. Resolve this
		// family before generic URI mappings so the role-list grant cannot authorize edits.
		RoleRouteGrant roleGrant = rbacRouteGrant(uri, method);
		if (roleGrant.matched()) {
			return roleGrant.permission() != null && userPermissions.contains(roleGrant.permission())
					? ServerResponseEntity.success(Boolean.TRUE) : forbidden();
		}
		// One permission can protect several methods/routes. Resolve product actions
		// explicitly instead of depending on the order of legacy URI mappings.
		RoleRouteGrant productGrant = productRouteGrant(uri, method, sysType);
		if (productGrant.matched()) {
			return productGrant.permission() != null && userPermissions.contains(productGrant.permission())
					? ServerResponseEntity.success(Boolean.TRUE) : forbidden();
		}

		RoleRouteGrant aftersaleGrant = aftersaleAndReviewGrant(uri, method, sysType);
		if (aftersaleGrant.matched()) {
			return aftersaleGrant.permission() != null && userPermissions.contains(aftersaleGrant.permission())
					? ServerResponseEntity.success(Boolean.TRUE) : forbidden();
		}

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
				|| uri.matches("^(/[^/]+)*/m/inventory(/.*)?$")
				|| uri.matches("^(/mall4cloud_product)?/(m|p)/spu(/.*)?$");
	}

	private RoleRouteGrant productRouteGrant(String uri, Integer method, Integer sysType) {
		String path = uri.startsWith("/mall4cloud_product/") ? uri.substring("/mall4cloud_product".length()) : uri;
		boolean merchant = Integer.valueOf(1).equals(sysType);
		boolean platform = Integer.valueOf(2).equals(sysType);
		boolean family = path.equals("/admin/spu") || path.startsWith("/admin/spu/")
				|| path.equals("/m/spu") || path.startsWith("/m/spu/")
				|| path.equals("/p/spu") || path.startsWith("/p/spu/");
		if (!family) return new RoleRouteGrant(false, null);
		String permission = null;
		if (Integer.valueOf(1).equals(method)) {
			if ("/admin/spu".equals(path) && (merchant || platform)
					|| "/admin/spu/page".equals(path) && merchant
					|| "/admin/spu/platform_page".equals(path) && platform) permission = "product:read";
			else if ("/p/spu/reviews/page".equals(path) && platform) permission = "product:review";
		} else if (Integer.valueOf(2).equals(method)) {
			if ("/admin/spu".equals(path) && merchant) permission = "product:write";
			else if (path.matches("^/m/spu/[1-9][0-9]{0,18}/submit-review$") && merchant) permission = "product:publish";
			else if (path.matches("^/p/spu/[1-9][0-9]{0,18}/review$") && platform) permission = "product:review";
			else if (path.matches("^/p/spu/[1-9][0-9]{0,18}/offline$") && platform) permission = "product:offline";
		} else if (Integer.valueOf(3).equals(method) && merchant) {
			if ("/admin/spu".equals(path) || "/admin/spu/update_spu_data".equals(path)) permission = "product:write";
			else if ("/admin/spu/prod_status".equals(path)) permission = "product:publish";
		} else if (Integer.valueOf(4).equals(method) && merchant && "/admin/spu".equals(path)) permission = "product:delete";
		return new RoleRouteGrant(true, permission);
	}

	private RoleRouteGrant rbacRouteGrant(String uri, Integer method) {
		String path = uri.startsWith("/mall4cloud_rbac/") ? uri.substring("/mall4cloud_rbac".length()) : uri;
		if (path.equals("/menu") || path.startsWith("/menu/")
				|| path.equals("/menu_permission") || path.startsWith("/menu_permission/")) {
			return new RoleRouteGrant(true, null);
		}
		if (!path.equals("/role") && !path.startsWith("/role/")) return new RoleRouteGrant(false, null);
		if (Integer.valueOf(1).equals(method)) {
			if ("/role/list".equals(path)) return new RoleRouteGrant(true, "role:read");
			if ("/role".equals(path) || "/role/page".equals(path)) return new RoleRouteGrant(true, "adm-role:read");
		}
		if ("/role".equals(path)) {
			if (Integer.valueOf(2).equals(method) || Integer.valueOf(3).equals(method)) return new RoleRouteGrant(true, "adm-role:write");
			if (Integer.valueOf(4).equals(method)) return new RoleRouteGrant(true, "adm-role:delete");
		}
		return new RoleRouteGrant(true, null);
	}

	private record RoleRouteGrant(boolean matched, String permission) { }

	/** These new management families never fall through to legacy unmapped-route access. */
	private RoleRouteGrant aftersaleAndReviewGrant(String uri, Integer method, Integer sysType) {
		String path = uri.replaceFirst("^/mall4cloud_(order|payment|product|multishop)(?=/)", "");
		boolean merchant = Integer.valueOf(1).equals(sysType), platform = Integer.valueOf(2).equals(sysType);
		boolean get = Integer.valueOf(1).equals(method), post = Integer.valueOf(2).equals(method);
		String id = "[1-9][0-9]{0,18}";
		String permission = null;
		if (path.equals("/m/aftersales") || path.startsWith("/m/aftersales/")) {
			if (merchant && get && (path.equals("/m/aftersales/page") || path.matches("/m/aftersales/" + id))) permission = "aftersale:read";
			if (merchant && post && path.matches("/m/aftersales/" + id + "/review")) permission = "aftersale:review";
			if (merchant && post && path.matches("/m/aftersales/" + id + "/inspect")) permission = "aftersale:inspect";
		} else if (path.equals("/m/refunds") || path.startsWith("/m/refunds/")) {
			if (merchant && get && path.matches("/m/refunds/" + id)) permission = "aftersale:read";
			if (merchant && post && path.matches("/m/refunds/" + id + "/retry")) permission = "refund:retry";
		} else if (path.equals("/m/return-address") || path.startsWith("/m/return-address/")) {
			if (merchant && path.equals("/m/return-address")) {
				if (get) permission = "shop:read";
				if (Integer.valueOf(3).equals(method)) permission = "shop:write";
			}
		} else if (path.equals("/m/reviews") || path.startsWith("/m/reviews/")) {
			if (merchant && get && (path.equals("/m/reviews/page") || path.matches("/m/reviews/" + id))) permission = "review:read";
			if (merchant && post && path.matches("/m/reviews/" + id + "/reply")) permission = "review:reply";
		} else if (path.equals("/p/reviews") || path.startsWith("/p/reviews/")) {
			if (platform && (get && (path.equals("/p/reviews/page") || path.matches("/p/reviews/" + id))
					|| post && path.matches("/p/reviews/" + id + "/review"))) permission = "review:audit";
		} else if (path.equals("/p/aftersales") || path.startsWith("/p/aftersales/")
				|| path.equals("/p/review-reports") || path.startsWith("/p/review-reports/")) {
			// Future arbitration/report handlers must explicitly register their own grants.
		} else return new RoleRouteGrant(false, null);
		return new RoleRouteGrant(true, permission);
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
