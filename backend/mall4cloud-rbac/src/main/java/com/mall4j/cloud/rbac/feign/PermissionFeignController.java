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
		if (uri == null || userId == null || userId <= 0 || sysType == null || method == null) return forbidden();
		boolean platformManagement = isPlatformManagementUri(uri);
		if (platformManagement && !Integer.valueOf(2).equals(sysType)) {
			return forbidden();
		}
		// Consumer order routes share the /p namespace with platform APIs. Keep
		// their exact family available only to consumer identities.
		if (isConsumerOrderRoute(uri)) {
			return Integer.valueOf(0).equals(sysType)
					? ServerResponseEntity.success(Boolean.TRUE) : forbidden();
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
		// The menu route and permission list are authenticated self-reads. The route
		// controller binds the requested sysType to the token and filters menu nodes
		// by these same permissions; these reads must not require a management menu.
		if (isRbacSelfRead(uri, method, sysType)) {
			return ServerResponseEntity.success(Boolean.TRUE);
		}

        MetadataGrant deliveryGrant = deliveryRouteGrant(uri, method, sysType, tenantId);
        if (deliveryGrant.matched()) {
            return deliveryGrant.permissions().stream().anyMatch(userPermissions::contains)
                    ? ServerResponseEntity.success(Boolean.TRUE) : forbidden();
        }

		if ("/m/service-policy".equals(uri) || "/mall4cloud_multishop/m/service-policy".equals(uri)) {
			if (!Integer.valueOf(1).equals(sysType) || tenantId == null || tenantId <= 0 || userId == null || userId <= 0) return forbidden();
			String policyPermission = Integer.valueOf(1).equals(method) ? "service-policy:read" : Integer.valueOf(3).equals(method) ? "service-policy:write" : null;
			return policyPermission != null && userPermissions.contains(policyPermission) ? ServerResponseEntity.success(Boolean.TRUE) : forbidden();
		}
        if ("/m/freight-rule".equals(uri) || "/mall4cloud_multishop/m/freight-rule".equals(uri)) {
            if (!Integer.valueOf(1).equals(sysType) || tenantId == null || tenantId <= 0 || userId == null || userId <= 0) return forbidden();
            String grant = Integer.valueOf(1).equals(method) ? "freight:read" : Integer.valueOf(3).equals(method) ? "freight:write" : null;
            return grant != null && userPermissions.contains(grant) ? ServerResponseEntity.success(Boolean.TRUE) : forbidden();
        }
        String operationsUri=uri.startsWith("/mall4cloud_multishop/")?uri.substring("/mall4cloud_multishop".length()):uri;
        if(operationsUri.matches("^/admin/hot_search(?:/page)?$")){
            if(!Integer.valueOf(1).equals(sysType)&&!Integer.valueOf(2).equals(sysType))return forbidden();
            if(operationsUri.endsWith("/page")&&!Integer.valueOf(1).equals(method))return forbidden();
            String grant=Integer.valueOf(1).equals(method)?"adm-hot:read":Integer.valueOf(2).equals(method)||Integer.valueOf(3).equals(method)?"adm-hot:write":Integer.valueOf(4).equals(method)?"adm-hot:delete":null;
            String legacy=(Integer.valueOf(1).equals(sysType)?"shop":"platform")+":hotSearch:"+(Integer.valueOf(2).equals(method)?"save":Integer.valueOf(3).equals(method)?"update":Integer.valueOf(4).equals(method)?"delete":"read");
            return grant!=null&&(userPermissions.contains(grant)||userPermissions.contains(legacy))?ServerResponseEntity.success(Boolean.TRUE):forbidden();
        }
        if(operationsUri.matches("^/[mp]/storefront(?:/(?:sections|banners)(?:/[1-9][0-9]{0,18}/(?:publish|disable|delete))?)?$")){
            boolean merchant=operationsUri.startsWith("/m/");if(!Integer.valueOf(merchant?1:2).equals(sysType))return forbidden();
            boolean action=operationsUri.matches(".*/[1-9][0-9]{0,18}/(?:publish|disable|delete)$");
            boolean root=operationsUri.endsWith("/storefront")||operationsUri.endsWith("/sections")||operationsUri.endsWith("/banners");
            String grant=Integer.valueOf(1).equals(method)&&root?"storefront:read":(root&&(Integer.valueOf(2).equals(method)||Integer.valueOf(3).equals(method)||Integer.valueOf(4).equals(method))||action&&Integer.valueOf(2).equals(method))?"storefront:write":null;
            return grant!=null&&userPermissions.contains(grant)?ServerResponseEntity.success(Boolean.TRUE):forbidden();
        }
        if(operationsUri.matches("^/[mp]/activities(?:/page|/(?:[1-9][0-9]{0,18}/)?(?:publish|disable))?$")){
            boolean merchant=operationsUri.startsWith("/m/");if(!Integer.valueOf(merchant?1:2).equals(sysType))return forbidden();
            String prefix=merchant?"m-act:":"p-act:";
            if(operationsUri.endsWith("/publish")||operationsUri.endsWith("/disable")){
                String action=operationsUri.endsWith("/publish")?"promotion:publish":"promotion:disable";
                return Integer.valueOf(2).equals(method)&&userPermissions.contains(prefix+"write")&&userPermissions.contains(action)?ServerResponseEntity.success(Boolean.TRUE):forbidden();
            }
            if(operationsUri.endsWith("/page")&&!Integer.valueOf(1).equals(method))return forbidden();
            String suffix=Integer.valueOf(1).equals(method)?"read":Integer.valueOf(2).equals(method)||Integer.valueOf(3).equals(method)?"write":Integer.valueOf(4).equals(method)?"delete":null;
            return suffix!=null&&userPermissions.contains(prefix+suffix)?ServerResponseEntity.success(Boolean.TRUE):forbidden();
        }
		// Role routes have different read/list/write/delete grants. Resolve this
		// family before generic URI mappings so the role-list grant cannot authorize edits.
		RoleRouteGrant roleGrant = rbacRouteGrant(uri, method, sysType);
		if (roleGrant.matched()) {
			return roleGrant.permission() != null && userPermissions.contains(roleGrant.permission())
					? ServerResponseEntity.success(Boolean.TRUE) : forbidden();
		}

		RoleRouteGrant configGrant = configRouteGrant(uri, method, sysType, tenantId);
		if (configGrant.matched()) {
			return userId != null && userId > 0 && configGrant.permission() != null
					&& userPermissions.contains(configGrant.permission())
					? ServerResponseEntity.success(Boolean.TRUE) : forbidden();
		}
		// One permission can protect several methods/routes. Resolve product actions
		// explicitly instead of depending on the order of legacy URI mappings.
		RoleRouteGrant productGrant = productRouteGrant(uri, method, sysType);
		if (productGrant.matched()) {
			return productGrant.permission() != null && userPermissions.contains(productGrant.permission())
					? ServerResponseEntity.success(Boolean.TRUE) : forbidden();
		}

		MetadataGrant metadataGrant = metadataRouteGrant(uri, method, sysType, tenantId);
		if (metadataGrant.matched()) {
			return metadataGrant.permissions().stream().anyMatch(userPermissions::contains)
					? ServerResponseEntity.success(Boolean.TRUE) : forbidden();
		}

		RoleRouteGrant aftersaleGrant = aftersaleAndReviewGrant(uri, method, sysType);
		if (aftersaleGrant.matched()) {
			return aftersaleGrant.permission() != null && userPermissions.contains(aftersaleGrant.permission())
					? ServerResponseEntity.success(Boolean.TRUE) : forbidden();
		}

		RoleRouteGrant marketingGrant = marketingRouteGrant(uri, method, sysType, tenantId);
		if (marketingGrant.matched()) {
			return userId != null && userId > 0 && marketingGrant.permission() != null
					&& userPermissions.contains(marketingGrant.permission())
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
		// Management route families are deny-by-default. Existing mapped resources
		// and exact grants above remain usable; a new endpoint must be registered
		// with its method, identity and permission before it can be reached.
		if (isManagementNamespaceUri(uri)) return forbidden();
		return ServerResponseEntity.success(Boolean.TRUE);
	}

	private String localPath(String uri) {
		return uri.replaceFirst("^/mall4cloud_[^/]+(?=/)", "");
	}

	private boolean isConsumerOrderRoute(String uri) {
		return localPath(uri).matches("^/p/myOrder(?:/.*)?$");
	}

	private boolean isManagementNamespaceUri(String uri) {
		String path = localPath(uri);
		return path.matches("^/(m|admin|platform|p)(?:/.*)?$");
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

	private RoleRouteGrant rbacRouteGrant(String uri, Integer method, Integer sysType) {
		String path = uri.startsWith("/mall4cloud_rbac/") ? uri.substring("/mall4cloud_rbac".length()) : uri;
		boolean platform = Integer.valueOf(2).equals(sysType);
		boolean merchant = Integer.valueOf(1).equals(sysType);
		if (path.equals("/menu") || path.startsWith("/menu/")) {
			if (Integer.valueOf(1).equals(method)) {
				if (("/menu".equals(path) || "/menu/page".equals(path)) && platform)
					return new RoleRouteGrant(true, "p-menu:read");
				if ("/menu/list_with_permissions".equals(path) && (platform || merchant))
					return new RoleRouteGrant(true, "role:write");
			}
			if ((Integer.valueOf(2).equals(method) || Integer.valueOf(3).equals(method))
					&& "/menu".equals(path) && platform)
				return new RoleRouteGrant(true, "p-menu:write");
			if (Integer.valueOf(4).equals(method) && "/menu".equals(path) && platform)
				return new RoleRouteGrant(true, "p-menu:delete");
			return new RoleRouteGrant(true, null);
		}
		if (path.equals("/menu_permission") || path.startsWith("/menu_permission/")) {
			if (Integer.valueOf(1).equals(method)) {
				if (("/menu_permission".equals(path) || "/menu_permission/page".equals(path)) && platform)
					return new RoleRouteGrant(true, "p-resource:read");
				if ("/menu_permission/list_by_menu".equals(path) && (platform || merchant))
					return new RoleRouteGrant(true, "role:write");
			}
			if ((Integer.valueOf(2).equals(method) || Integer.valueOf(3).equals(method))
					&& "/menu_permission".equals(path) && platform)
				return new RoleRouteGrant(true, "p-resource:write");
			if (Integer.valueOf(4).equals(method) && "/menu_permission".equals(path) && platform)
				return new RoleRouteGrant(true, "p-resource:delete");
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

	private boolean isRbacSelfRead(String uri, Integer method, Integer sysType) {
		if (!Integer.valueOf(1).equals(method)
				|| (!Integer.valueOf(1).equals(sysType) && !Integer.valueOf(2).equals(sysType))) return false;
		String path = uri.startsWith("/mall4cloud_rbac/") ? uri.substring("/mall4cloud_rbac".length()) : uri;
		return "/menu/route".equals(path) || "/menu/list_menu_ids".equals(path)
				|| "/menu_permission/list".equals(path);
	}

	private record RoleRouteGrant(boolean matched, String permission) { }
	private record MetadataGrant(boolean matched, List<String> permissions) { }

    /** The same capability can protect several exact endpoints. Resolve before the single-URI legacy catalog. */
    private MetadataGrant deliveryRouteGrant(String uri, Integer method, Integer type, Long tenant) {
        String path = localPath(uri), id = "[1-9][0-9]{0,18}";
        boolean platform = Integer.valueOf(2).equals(type) && (tenant == null || tenant == 0);
        boolean merchant = Integer.valueOf(1).equals(type) && tenant != null && tenant > 0;
        boolean get = Integer.valueOf(1).equals(method), post = Integer.valueOf(2).equals(method);
        boolean put = Integer.valueOf(3).equals(method), delete = Integer.valueOf(4).equals(method);
        String service = null, grant = null;
        List<String> grants = List.of();
        if (path.equals("/p/dashboard") || path.startsWith("/p/dashboard/")) {
            service = "platform"; if (platform && get && path.equals("/p/dashboard")) grant = "dashboard:read";
        } else if (path.equals("/m/dashboard") || path.startsWith("/m/dashboard/")) {
            service = "multishop"; if (merchant && get && path.equals("/m/dashboard")) grant = "dashboard:read";
        } else if (path.equals("/p/monitoring") || path.startsWith("/p/monitoring/")) {
            service = "platform"; if (platform && get && path.equals("/p/monitoring")) grant = "monitor:read";
        } else if (path.equals("/p/members") || path.startsWith("/p/members/") || path.equals("/p/member-levels") || path.startsWith("/p/member-levels/")) {
            service = "user";
            if (platform && get && (path.equals("/p/members") || path.equals("/p/members/page") || path.matches("/p/members/"+id) || path.equals("/p/member-levels"))) grant="member:read";
            if (platform && (put && (path.equals("/p/members") || path.matches("/p/members/"+id)) || (put || post) && path.equals("/p/member-levels"))) grant="member:write";
        } else if (path.equals("/m/member-levels") || path.startsWith("/m/member-levels/")) {
            service="user"; if (merchant && get && path.equals("/m/member-levels")) grant="member-level:read";
        } else if (path.equals("/p/exchanges") || path.startsWith("/p/exchanges/")) {
            service="product";
            if (platform && get && (path.equals("/p/exchanges") || path.equals("/p/exchanges/page"))) grant="p-exchange:read";
            if (platform && (post || put) && path.equals("/p/exchanges")) grant="p-exchange:write";
            if (platform && delete && path.equals("/p/exchanges")) grant="p-exchange:delete";
        } else if (path.equals("/p/balance") || path.startsWith("/p/balance/")) {
            service="payment";
            if (platform && get && path.matches("/p/balance/accounts/"+id)) grant="balance:read";
            if (platform && post && path.equals("/p/balance/test-credits")) grant="balance:test-credit";
        } else if (path.equals("/p/shop_applications") || path.startsWith("/p/shop_applications/")) {
            service="multishop";
            if (platform && get && (path.equals("/p/shop_applications/page") || path.matches("/p/shop_applications/"+id))) grants=List.of("application:read", "application:review");
            if (platform && post && path.matches("/p/shop_applications/"+id+"/review")) grant="application:review";
        } else if (path.equals("/m/shop_detail/info")) {
            service="multishop"; if (merchant && (get || put)) grant=get?"shop:read":"shop:write";
        } else if (path.equals("/platform/shop_detail") || path.startsWith("/platform/shop_detail/") || path.equals("/platform/shops") || path.startsWith("/platform/shops/")) {
            service="multishop";
            if (platform && get && (path.equals("/platform/shop_detail/page") || path.equals("/platform/shop_detail/info"))) grant="shop:read";
            if (platform && put && (path.equals("/platform/shop_detail/update_shop") || path.equals("/platform/shop_detail/reset_shop_password"))) grant="shop:write";
            if (platform && post && path.matches("/platform/shops/"+id+"/business-status")) grant="shop:status";
        }
        if (service == null) return new MetadataGrant(false, List.of());
        if (!servicePathMatches(uri, path, service)) return new MetadataGrant(true, List.of());
        return new MetadataGrant(true, grant == null ? grants : List.of(grant));
    }

	/** Product dictionaries use different read/create/update/delete rights; never accept a legacy wrong-method row. */
	private MetadataGrant metadataRouteGrant(String uri, Integer method, Integer sysType, Long tenantId) {
		String path = localPath(uri);
		String kind;
		String base;
		if (path.equals("/admin/category") || path.startsWith("/admin/category/")) { kind = "category"; base = "/admin/category"; }
		else if (path.equals("/admin/attr") || path.startsWith("/admin/attr/")) { kind = "attr"; base = "/admin/attr"; }
		else if (path.equals("/platform/brand") || path.startsWith("/platform/brand/")) { kind = "brand"; base = "/platform/brand"; }
		else return new MetadataGrant(false, List.of());
		boolean merchant = Integer.valueOf(1).equals(sysType) && tenantId != null && tenantId > 0;
		boolean platform = Integer.valueOf(2).equals(sysType) && (tenantId == null || tenantId == 0L);
		if (!servicePathMatches(uri, path, "product") || !(merchant || platform) || kind.equals("brand") && !platform)
			return new MetadataGrant(true, List.of());
		String alias = "adm-" + switch (kind) { case "category" -> "cat"; case "attr" -> "attr"; default -> "brand"; };
		List<String> grants = new java.util.ArrayList<>();
		if (Integer.valueOf(1).equals(method)) {
			boolean read = path.equals(base)
					|| kind.equals("category") && (path.equals(base + "/platform_categories") || path.equals(base + "/get_list_by_parent_id")
						|| merchant && path.equals(base + "/shop_categories"))
					|| kind.equals("attr") && (path.equals(base + "/page") || path.equals(base + "/get_attrs_by_category_id")
						|| merchant && path.equals(base + "/get_shop_attrs"))
					|| kind.equals("brand") && path.equals(base + "/page");
			if (read) {
				grants.add("product:" + kind + ":read"); grants.add(alias + ":read");
				if (kind.equals("brand")) grants.add("p-brand:read");
				if (kind.equals("category") && merchant) {
					if (path.endsWith("/shop_categories")) grants.add("product:category:shopRead");
					if (path.endsWith("/platform_categories")) grants.add("product:category:platformRead");
					if (path.endsWith("/get_list_by_parent_id")) grants.add("product:category:childRead");
				}
			}
		} else if (Integer.valueOf(2).equals(method) && path.equals(base)) {
			grants.add("product:" + kind + ":save"); grants.add(alias + ":write");
			if (kind.equals("brand")) grants.add("p-brand:write");
		} else if (Integer.valueOf(3).equals(method)) {
			String action = path.equals(base) ? "update"
					: kind.equals("category") && path.equals(base + "/category_enable_or_disable") ? "enableOrDisable"
					: kind.equals("brand") && path.equals(base + "/update_brand_status") ? "status" : null;
			if (action != null) {
				grants.add("product:" + kind + ":" + action); grants.add(alias + ":write");
				if (kind.equals("brand")) grants.add("p-brand:write");
			}
		} else if (Integer.valueOf(4).equals(method) && path.equals(base)) {
			grants.add("product:" + kind + ":delete"); grants.add(alias + ":delete");
			if (kind.equals("brand")) grants.add("p-brand:delete");
		}
		return new MetadataGrant(true, grants);
	}

	private RoleRouteGrant configRouteGrant(String uri, Integer method, Integer sysType, Long tenantId) {
		String path = localPath(uri);
		if (!(path.equals("/p/config") || path.startsWith("/p/config/")
				|| path.equals("/sys_config") || path.startsWith("/sys_config/"))) return new RoleRouteGrant(false, null);
		boolean platform = Integer.valueOf(2).equals(sysType) && (tenantId == null || tenantId == 0L)
				&& servicePathMatches(uri, path, "platform");
		String grant = null;
		if (platform && Integer.valueOf(1).equals(method) && (path.equals("/p/config")
				|| path.equals("/p/config/page") || path.matches("/sys_config/info/site\\.[A-Za-z]+"))) grant = "config:read";
		if (platform && Integer.valueOf(2).equals(method) && path.equals("/sys_config/save")) grant = "config:write";
		return new RoleRouteGrant(true, grant);
	}

	/** Public coupon facades have distinct service owners; a wrong service prefix never falls back. */
	private RoleRouteGrant marketingRouteGrant(String uri, Integer method, Integer sysType, Long tenantId) {
		String path = localPath(uri);
		boolean merchantCoupons = path.equals("/m/coupons") || path.startsWith("/m/coupons/");
		boolean platformCoupons = path.equals("/p/coupons") || path.startsWith("/p/coupons/");
		boolean points = path.equals("/p/points") || path.startsWith("/p/points/");
		if (!merchantCoupons && !platformCoupons && !points) return new RoleRouteGrant(false, null);
		boolean merchant = Integer.valueOf(1).equals(sysType) && tenantId != null && tenantId > 0;
		boolean platform = Integer.valueOf(2).equals(sysType) && (tenantId == null || tenantId == 0L);
		if (points) {
			return new RoleRouteGrant(true, platform && servicePathMatches(uri, path, "user")
					&& Integer.valueOf(2).equals(method) && path.equals("/p/points/adjustments")
					? "points:adjust" : null);
		}
		if (merchantCoupons && (!merchant || !servicePathMatches(uri, path, "multishop"))
				|| platformCoupons && (!platform || !servicePathMatches(uri, path, "platform")))
			return new RoleRouteGrant(true, null);
		String base = merchantCoupons ? "/m/coupons" : "/p/coupons";
		String prefix = merchantCoupons ? "m-coupon" : "p-coupon";
		String permission = null;
		if (Integer.valueOf(1).equals(method) && (path.equals(base) || path.equals(base + "/page")))
			permission = prefix + ":read";
		else if ((Integer.valueOf(2).equals(method) || Integer.valueOf(3).equals(method)) && path.equals(base))
			permission = prefix + ":write";
		else if (Integer.valueOf(4).equals(method) && path.equals(base)) permission = prefix + ":delete";
		else if (Integer.valueOf(2).equals(method) && path.matches(base + "/[1-9][0-9]{0,18}/publish"))
			permission = "promotion:publish";
		else if (Integer.valueOf(2).equals(method) && path.matches(base + "/[1-9][0-9]{0,18}/disable"))
			permission = "promotion:disable";
		return new RoleRouteGrant(true, permission);
	}

	private boolean servicePathMatches(String uri, String localPath, String service) {
		return uri.equals(localPath) || uri.equals("/mall4cloud_" + service + localPath);
	}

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
		} else if (path.equals("/p/aftersales") || path.startsWith("/p/aftersales/")) {
			if (platform && get && (path.equals("/p/aftersales/page") || path.matches("/p/aftersales/" + id)))
				permission = "aftersale:arbitrate";
			if (platform && post && path.matches("/p/aftersales/" + id + "/arbitrate"))
				permission = "aftersale:arbitrate";
		} else if (path.equals("/p/review-reports") || path.startsWith("/p/review-reports/")) {
			if (platform && get && path.equals("/p/review-reports/page")) permission = "review:audit";
			if (platform && post && path.matches("/p/review-reports/" + id + "/resolve")) permission = "review:audit";
		} else if (path.equals("/p/shop_applications") || path.startsWith("/p/shop_applications/")) {
			if (platform && get && (path.equals("/p/shop_applications/page")
					|| path.matches("/p/shop_applications/" + id))) permission = "application:review";
			if (platform && post && path.matches("/p/shop_applications/" + id + "/review"))
				permission = "application:review";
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
