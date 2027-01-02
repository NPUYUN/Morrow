package com.mall4j.cloud.rbac.feign;

/** Explicit method grants for resources sharing one permission code across paths.
 * menu_permission has a unique(permission,biz_type) key; one row cannot enumerate
 * every path. Both AuthFilter's local path and service-qualified checks use this
 * same closed mapping. */
final class TakeoverRouteGrant {
    record Grant(boolean matched, String permission) {}
    private TakeoverRouteGrant() {}

    static Grant resolve(String uri, Integer method, Integer type) {
        if (uri == null) return new Grant(false, null);
        String service = null, path = uri;
        if (uri.startsWith("/mall4cloud_")) {
            int slash = uri.indexOf('/', 1);
            if (slash < 0) return new Grant(false, null);
            service = uri.substring(1, slash);
            path = uri.substring(slash);
        }
        String expected = null, permission = null;
        int identity = 2;
        if(path.equals("/admin/category/page")) {
            expected="mall4cloud_product";identity=Integer.valueOf(1).equals(type)?1:2;
            if(Integer.valueOf(1).equals(method))permission="product:category:read";
        } else if(path.equals("/p/notices") || path.equals("/p/notices/page")) {
            expected="mall4cloud_platform";
            if(Integer.valueOf(1).equals(method))permission="p-notice:read";
            else if(path.equals("/p/notices"))permission=Integer.valueOf(2).equals(method)||Integer.valueOf(3).equals(method)?"p-notice:write":Integer.valueOf(4).equals(method)?"p-notice:delete":null;
        } else if(path.equals("/p/audit-logs/page") || path.equals("/m/audit-logs/page")) {
            identity=path.startsWith("/m/")?1:2;expected=identity==1?"mall4cloud_multishop":"mall4cloud_platform";
            if(Integer.valueOf(1).equals(method))permission="audit:read";
        } else if (path.equals("/m/shop_user") || path.equals("/m/shop_user/page") || path.equals("/sys_user") || path.equals("/sys_user/page")) {
            identity = path.startsWith("/m/") ? 1 : 2;
            expected = identity == 1 ? "mall4cloud_multishop" : "mall4cloud_platform";
            String prefix = identity == 1 ? "m-staff:" : "p-staff:";
            if (Integer.valueOf(1).equals(method)) permission = prefix + "read";
            else if (!path.endsWith("/page")) permission = Integer.valueOf(2).equals(method) || Integer.valueOf(3).equals(method) ? prefix + "write" : Integer.valueOf(4).equals(method) ? prefix + "delete" : null;
        } else if (path.equals("/shop_user/account") || path.equals("/sys_user/account")) {
            identity = path.startsWith("/shop_user") ? 1 : 2;
            expected = identity == 1 ? "mall4cloud_multishop" : "mall4cloud_platform";
            if (Integer.valueOf(1).equals(method) || Integer.valueOf(2).equals(method) || Integer.valueOf(3).equals(method)) permission = "employee:account";
        } else if (path.matches("^/p/members(?:/page|/[1-9][0-9]{0,18})?$")) {
            expected = "mall4cloud_user";
            if (Integer.valueOf(1).equals(method)) permission = "member:read";
            if (Integer.valueOf(3).equals(method) && path.matches(".*/[1-9][0-9]{0,18}$")) permission = "member:write";
        } else if (path.matches("^/m/order/[1-9][0-9]{0,18}/internal-note$")) {
            expected = "mall4cloud_order";
            identity = 1;
            if (Integer.valueOf(1).equals(method)) permission = "order:read";
            else if (Integer.valueOf(3).equals(method)) permission = "order:note:write";
        } else if (path.matches("^/m/orders/[1-9][0-9]{0,18}/invoice(?:/document)?$")) {
            expected="mall4cloud_order";identity=1;
            if(Integer.valueOf(1).equals(method) || Integer.valueOf(2).equals(method))permission="invoice:process";
        } else if (path.equals("/p/member-levels")) {
            expected = "mall4cloud_user";
            permission = Integer.valueOf(1).equals(method) ? "member:read" :
                    Integer.valueOf(2).equals(method) || Integer.valueOf(3).equals(method) ? "member:write" : null;
        } else if (path.equals("/m/member-levels")) {
            expected = "mall4cloud_user"; identity = 1;
            if (Integer.valueOf(1).equals(method)) permission = "member-level:read";
        } else if (path.equals("/p/exchanges") || path.equals("/p/exchanges/page")) {
            expected = "mall4cloud_product";
            if (Integer.valueOf(1).equals(method)) permission = "p-exchange:read";
            else if (path.equals("/p/exchanges")) permission = Integer.valueOf(2).equals(method) || Integer.valueOf(3).equals(method) ? "p-exchange:write" : Integer.valueOf(4).equals(method) ? "p-exchange:delete" : null;
        } else if (path.matches("^/p/balance/accounts/[1-9][0-9]{0,18}$")) {
            expected = "mall4cloud_payment";
            if (Integer.valueOf(1).equals(method)) permission = "balance:read";
        } else if (path.equals("/p/balance/test-credits")) {
            expected = "mall4cloud_payment";
            if (Integer.valueOf(2).equals(method)) permission = "balance:test-credit";
        } else if (path.matches("^/p/shop_applications(?:/page|/[1-9][0-9]{0,18}(?:/review|/qualifications/[1-9][0-9]{0,18})?)$")) {
            expected = "mall4cloud_multishop";
            if (path.endsWith("/review")) { if (Integer.valueOf(2).equals(method)) permission = "application:review"; }
            else if (Integer.valueOf(1).equals(method)) permission = "application:read";
        } else if (path.equals("/m/shop_detail/info")) {
            expected = "mall4cloud_multishop"; identity = 1;
            permission = Integer.valueOf(1).equals(method) ? "shop:read" : Integer.valueOf(3).equals(method) ? "shop:write" : null;
        } else if (path.equals("/platform/shop_detail/reset_shop_password")) {
            expected = "mall4cloud_multishop";
            if (Integer.valueOf(3).equals(method)) permission = "shop:account";
        } else if (path.matches("^/platform/shop_detail/(?:page|info|update_shop)$")) {
            expected = "mall4cloud_multishop";
            if (path.endsWith("/update_shop")) { if (Integer.valueOf(3).equals(method)) permission = "shop:write"; }
            else if (Integer.valueOf(1).equals(method)) permission = "shop:read";
        } else if (path.matches("^/platform/shops/[1-9][0-9]{0,18}/business-status$")) {
            expected = "mall4cloud_multishop";
            if (Integer.valueOf(2).equals(method)) permission = "shop:status";
        } else if (path.equals("/p/monitoring")) {
            expected = "mall4cloud_platform";
            if (Integer.valueOf(1).equals(method)) permission = "monitor:read";
        } else if (path.equals("/m/dashboard") || path.equals("/p/dashboard")) {
            identity = path.startsWith("/m/") ? 1 : 2;
            expected = identity == 1 ? "mall4cloud_multishop" : "mall4cloud_platform";
            if (Integer.valueOf(1).equals(method)) permission = "dashboard:read";
        }
        if (expected == null) return new Grant(false, null);
        if (!Integer.valueOf(identity).equals(type) || service != null && !service.equals(expected)) permission = null;
        return new Grant(true, permission);
    }
}
