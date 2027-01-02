package com.mall4j.cloud.rbac.feign;

import com.mall4j.cloud.api.rbac.bo.UriPermissionBO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.rbac.service.MenuPermissionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class PermissionFeignControllerTest {
    private MenuPermissionService service;
    private PermissionFeignController controller;

    @BeforeEach
    void setUp() {
        service = mock(MenuPermissionService.class);
        controller = new PermissionFeignController();
        ReflectionTestUtils.setField(controller, "menuPermissionService", service);
    }

    @Test
    void internalNotesRequireTheOrderServiceAndBothGrantsForWrites() {
        String local = "/m/order/5001/internal-note";
        when(service.listUserPermissions(8L, 1, 72L, false)).thenReturn(List.of("order:read"));
        when(service.listUserPermissions(9L, 1, 72L, false)).thenReturn(List.of("order:note:write"));
        var both = List.of("order:read", "order:note:write");
        when(service.listUserPermissions(10L, 1, 72L, false)).thenReturn(both);
        when(service.listUserPermissions(10L, 2, null, false)).thenReturn(both);
        for (String path : List.of(local, "/mall4cloud_order" + local)) {
            assertTrue(controller.checkPermission(8L, 1, path, 0, 72L, 1).isSuccess());
            assertFalse(controller.checkPermission(8L, 1, path, 0, 72L, 3).isSuccess());
            assertFalse(controller.checkPermission(9L, 1, path, 0, 72L, 3).isSuccess());
            assertTrue(controller.checkPermission(10L, 1, path, 0, 72L, 3).isSuccess());
            assertFalse(controller.checkPermission(10L, 1, path, 0, 72L, 2).isSuccess());
            assertFalse(controller.checkPermission(10L, 2, path, 0, null, 1).isSuccess());
            assertFalse(controller.checkPermission(10L, 1, path, 0, null, 1).isSuccess());
        }
        assertFalse(controller.checkPermission(10L, 1, "/mall4cloud_product" + local, 0, 72L, 3).isSuccess());
    }

    @Test
    void deliveryCapabilitiesProtectBothFilterLocalAndServicePrefixedPaths() {
        record Route(String service, String path, int method, int type, String grant) { }
        for (Route route : List.of(
                new Route("platform","/p/dashboard",1,2,"dashboard:read"),
                new Route("multishop","/m/dashboard",1,1,"dashboard:read"),
                new Route("platform","/p/monitoring",1,2,"monitor:read"),
                new Route("user","/p/members/page",1,2,"member:read"),
                new Route("user","/p/members/123",3,2,"member:write"),
                new Route("user","/p/member-levels",2,2,"member:write"),
                new Route("user","/m/member-levels",1,1,"member-level:read"),
                new Route("product","/p/exchanges/page",1,2,"p-exchange:read"),
                new Route("product","/p/exchanges",4,2,"p-exchange:delete"),
                new Route("payment","/p/balance/accounts/123",1,2,"balance:read"),
                new Route("payment","/p/balance/test-credits",2,2,"balance:test-credit"),
                new Route("multishop","/p/shop_applications/page",1,2,"application:read"),
                new Route("multishop","/p/shop_applications/123/review",2,2,"application:review"),
                new Route("multishop","/m/shop_detail/info",3,1,"shop:write"),
                new Route("multishop","/platform/shop_detail/info",1,2,"shop:read"),
                new Route("multishop","/platform/shops/123/business-status",2,2,"shop:status"))) {
            Long tenant = route.type()==1 ? 72L : null;
            when(service.listUserPermissions(8L,route.type(),tenant,false)).thenReturn(List.of(route.grant()));
            assertTrue(controller.checkPermission(8L,route.type(),route.path(),0,tenant,route.method()).isSuccess(),route.path());
            assertTrue(controller.checkPermission(8L,route.type(),"/mall4cloud_"+route.service()+route.path(),0,tenant,route.method()).isSuccess(),route.path());
            assertEquals("FORBIDDEN",controller.checkPermission(8L,route.type(),"/mall4cloud_biz"+route.path(),0,tenant,route.method()).getCode());
            when(service.listUserPermissions(8L,route.type(),tenant,false)).thenReturn(List.of());
            assertEquals("FORBIDDEN",controller.checkPermission(8L,route.type(),route.path(),0,tenant,route.method()).getCode());
        }
    }

    @Test
    void shopPasswordResetRequiresAccountPermissionAndPut() {
        String path = "/platform/shop_detail/reset_shop_password";
        when(service.listUserPermissions(8L, 2, null, false)).thenReturn(List.of("shop:write"));
        when(service.listUserPermissions(9L, 2, null, false)).thenReturn(List.of("shop:account"));
        for (String uri : List.of(path, "/mall4cloud_multishop" + path)) {
            assertEquals("FORBIDDEN", controller.checkPermission(8L, 2, uri, 0, null, 3).getCode());
            assertTrue(controller.checkPermission(9L, 2, uri, 0, null, 3).isSuccess());
            for (int method : List.of(1, 2, 4)) {
                assertEquals("FORBIDDEN", controller.checkPermission(9L, 2, uri, 0, null, method).getCode());
            }
        }
        assertEquals("FORBIDDEN", controller.checkPermission(9L, 2, "/mall4cloud_user" + path, 0, null, 3).getCode());
        verify(service, never()).listUriPermissionInfo(anyInt());
    }

    @Test
    void platformRoutesRejectShopTenantEvenForAdministrators() {
        for (long tenant : List.of(72L, -1L)) {
            for (String uri : List.of("/p/dashboard", "/mall4cloud_platform/p/dashboard", "/sys_user/info")) {
                assertEquals("FORBIDDEN", controller.checkPermission(8L, 2, uri, 1, tenant, 1).getCode());
            }
        }
        verifyNoInteractions(service);
        when(service.listUserPermissions(8L, 2, 0L, true)).thenReturn(List.of("dashboard:read"));
        assertTrue(controller.checkPermission(8L, 2, "/p/dashboard", 1, 0L, 1).isSuccess());
    }

    @Test
    void dashboardAndMemberReadsCannotAuthorizeUnknownActionsOrWrongMethods() {
        when(service.listUserPermissions(8L,2,null,false)).thenReturn(List.of("dashboard:read","monitor:read","member:read","p-exchange:read","shop:read"));
        for(String path:List.of("/p/dashboard","/p/monitoring","/p/members/page","/p/exchanges/page","/platform/shop_detail/info"))
            assertEquals("FORBIDDEN",controller.checkPermission(8L,2,path,0,null,2).getCode());
        for(String path:List.of("/p/dashboard/forged","/p/monitoring/forged","/p/members/123/delete","/p/exchanges/forged","/platform/shop_detail/forged"))
            assertEquals("FORBIDDEN",controller.checkPermission(8L,2,path,0,null,1).getCode());
        when(service.listUserPermissions(8L,1,72L,false)).thenReturn(List.of("dashboard:read","monitor:read","member:read"));
        assertEquals("FORBIDDEN",controller.checkPermission(8L,1,"/p/dashboard",0,72L,1).getCode());
        assertEquals("FORBIDDEN",controller.checkPermission(8L,1,"/p/monitoring",0,72L,1).getCode());
        verify(service, never()).listUriPermissionInfo(anyInt());
    }

    @Test
    void storefrontSettingsRequireExactPlatformCapabilitiesAndServicePrefix() {
        when(service.listUserPermissions(8L, 2, null, false)).thenReturn(List.of("config:read"));
        assertTrue(controller.checkPermission(8L,2,"/mall4cloud_platform/p/config/page",0,null,1).isSuccess());
        assertTrue(controller.checkPermission(8L,2,"/p/config",0,null,1).isSuccess());
        assertEquals("FORBIDDEN",controller.checkPermission(8L,2,"/mall4cloud_platform/sys_config/save",0,null,2).getCode());
        assertEquals("FORBIDDEN",controller.checkPermission(8L,2,"/mall4cloud_user/p/config/page",0,null,1).getCode());
        assertEquals("FORBIDDEN",controller.checkPermission(8L,2,"/sys_config/info/payment.secret",0,null,1).getCode());
        when(service.listUserPermissions(8L, 2, null, false)).thenReturn(List.of("config:write"));
        assertTrue(controller.checkPermission(8L,2,"/sys_config/save",0,null,2).isSuccess());
        assertEquals("FORBIDDEN",controller.checkPermission(8L,2,"/sys_config/save",0,null,3).getCode());
        assertEquals("FORBIDDEN",controller.checkPermission(8L,2,"/p/config",0,null,4).getCode());
        when(service.listUserPermissions(8L,1,77L,false)).thenReturn(List.of("config:read","config:write"));
        assertEquals("FORBIDDEN",controller.checkPermission(8L,1,"/p/config/page",0,77L,1).getCode());
        assertEquals("FORBIDDEN",controller.checkPermission(8L,1,"/sys_config/save",0,77L,2).getCode());
    }

    @Test
    void productDictionaryGrantsAreBoundToTheActionAndIdentityInsteadOfLegacyRows() {
        record Action(String route, int method, int type, String permission) { }
        for (Action action : List.of(
                new Action("/admin/category/shop_categories",1,1,"product:category:shopRead"),
                new Action("/admin/category/platform_categories",1,1,"product:category:platformRead"),
                new Action("/admin/category",2,1,"adm-cat:write"),
                new Action("/admin/category",3,2,"product:category:update"),
                new Action("/admin/category/category_enable_or_disable",3,2,"adm-cat:write"),
                new Action("/admin/category",4,1,"product:category:delete"),
                new Action("/admin/attr/page",1,1,"adm-attr:read"),
                new Action("/admin/attr",2,2,"product:attr:save"),
                new Action("/admin/attr",3,1,"adm-attr:write"),
                new Action("/admin/attr",4,2,"product:attr:delete"),
                new Action("/platform/brand/page",1,2,"p-brand:read"),
                new Action("/platform/brand",2,2,"p-brand:write"),
                new Action("/platform/brand/update_brand_status",3,2,"product:brand:status"),
                new Action("/platform/brand",4,2,"p-brand:delete"))) {
            Long tenant = action.type()==1?77L:null;
            when(service.listUserPermissions(8L,action.type(),tenant,false)).thenReturn(List.of(action.permission()));
            assertTrue(controller.checkPermission(8L,action.type(),"/mall4cloud_product"+action.route(),0,tenant,action.method()).isSuccess(),action.toString());
            assertEquals("FORBIDDEN",controller.checkPermission(8L,action.type(),"/mall4cloud_user"+action.route(),0,tenant,action.method()).getCode());
            when(service.listUserPermissions(8L,action.type(),tenant,false)).thenReturn(List.of());
            assertEquals("FORBIDDEN",controller.checkPermission(8L,action.type(),action.route(),0,tenant,action.method()).getCode());
        }
        when(service.listUserPermissions(8L,2,null,false)).thenReturn(List.of("product:attr:delete"));
        assertEquals("FORBIDDEN",controller.checkPermission(8L,2,"/admin/attr",0,null,1).getCode());
        assertTrue(controller.checkPermission(8L,2,"/admin/attr",0,null,4).isSuccess());
        when(service.listUserPermissions(8L,1,77L,false)).thenReturn(List.of("p-brand:read","p-brand:write","p-brand:delete"));
        assertEquals("FORBIDDEN",controller.checkPermission(8L,1,"/platform/brand/page",0,77L,1).getCode());
    }

    @Test
    void unmappedManagementUrisAreDenied() {
        when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of());
        when(service.listUriPermissionInfo(1)).thenReturn(List.of());

        ServerResponseEntity<Boolean> result = controller.checkPermission(8L, 1,
                "/m/inventory/page", 0, 77L, 1);

        assertEquals("FORBIDDEN", result.getCode());
        assertFalse(result.isSuccess());
        verify(service).listUserPermissions(8L, 1, 77L, false);
    }

    @Test
    void aftersaleReviewAndRefundRoutesRequireExactRoleAndCapability() {
        record Action(String path,int method,int identity,String grant) { }
        List<Action> actions=List.of(
            new Action("/mall4cloud_order/m/aftersales/page",1,1,"aftersale:read"),
            new Action("/m/aftersales/123",1,1,"aftersale:read"),
            new Action("/m/aftersales/123/review",2,1,"aftersale:review"),
            new Action("/m/aftersales/123/inspect",2,1,"aftersale:inspect"),
            new Action("/mall4cloud_payment/m/refunds/123",1,1,"aftersale:read"),
            new Action("/mall4cloud_payment/m/refunds/123/retry",2,1,"refund:retry"),
            new Action("/mall4cloud_multishop/m/return-address",1,1,"shop:read"),
            new Action("/m/return-address",3,1,"shop:write"),
            new Action("/mall4cloud_product/m/reviews/page",1,1,"review:read"),
            new Action("/m/reviews/123/reply",2,1,"review:reply"),
            new Action("/mall4cloud_product/p/reviews/page",1,2,"review:audit"),
            new Action("/p/reviews/123",1,2,"review:audit"),
            new Action("/p/reviews/123/review",2,2,"review:audit"));
        for(Action action:actions) {
            Long tenant=action.identity()==1?77L:null;
            when(service.listUserPermissions(8L,action.identity(),tenant,false)).thenReturn(List.of());
            assertEquals("FORBIDDEN",controller.checkPermission(8L,action.identity(),action.path(),0,tenant,action.method()).getCode());
            when(service.listUserPermissions(8L,action.identity(),tenant,false)).thenReturn(List.of(action.grant()));
            assertTrue(controller.checkPermission(8L,action.identity(),action.path(),0,tenant,action.method()).isSuccess());
            int wrong=action.identity()==1?2:1;Long wrongTenant=wrong==1?77L:null;
            when(service.listUserPermissions(8L,wrong,wrongTenant,false)).thenReturn(List.of(action.grant()));
            assertEquals("FORBIDDEN",controller.checkPermission(8L,wrong,action.path(),0,wrongTenant,action.method()).getCode());
        }
    }

    @Test
    void merchantMessagesRequireOrderOrAftersaleReadAndRemainMerchantOnly() {
        record Action(String path, int method) { }
        for (Action action : List.of(
                new Action("/mall4cloud_order/m/messages/page", 1),
                new Action("/mall4cloud_order/m/messages/unread-count", 1),
                new Action("/mall4cloud_order/m/messages/read", 3))) {
            when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of("review:read"));
            assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, action.path(), 0, 77L, action.method()).getCode());
            when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of("order:read"));
            assertTrue(controller.checkPermission(8L, 1, action.path(), 0, 77L, action.method()).isSuccess());
            when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of("aftersale:read"));
            assertTrue(controller.checkPermission(8L, 1, action.path(), 0, 77L, action.method()).isSuccess());
            when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of("order:ship"));
            assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, action.path(), 0, 77L, action.method()).getCode());
            when(service.listUserPermissions(8L, 2, null, false)).thenReturn(List.of("order:read", "aftersale:read"));
            assertEquals("FORBIDDEN", controller.checkPermission(8L, 2, action.path(), 0, null, action.method()).getCode());
            when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of("order:read"));
            assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, action.path(), 0, 77L, 2).getCode());
        }
        when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of("order:read"));
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, "/mall4cloud_order/m/messages/123", 0, 77L, 1).getCode());
    }

    @Test
    void platformArbitrationReviewReportAndApplicationUseTheirExactPermissions() {
        record Action(String path, int method, String permission) { }
        List<Action> actions = List.of(
                new Action("/mall4cloud_order/p/aftersales/page", 1, "aftersale:arbitrate"),
                new Action("/p/aftersales/123", 1, "aftersale:arbitrate"),
                new Action("/p/aftersales/123/arbitrate", 2, "aftersale:arbitrate"),
                new Action("/mall4cloud_product/p/review-reports/page", 1, "review:audit"),
                new Action("/p/review-reports/123/resolve", 2, "review:audit"),
                new Action("/mall4cloud_multishop/p/shop_applications/page", 1, "application:read"),
                new Action("/p/shop_applications/123", 1, "application:read"),
                new Action("/p/shop_applications/123/review", 2, "application:review"));
        for (Action action : actions) {
            when(service.listUserPermissions(8L, 2, null, false)).thenReturn(List.of());
            assertEquals("FORBIDDEN", controller.checkPermission(8L, 2, action.path(), 0, null,
                    action.method()).getCode(), action.toString());
            when(service.listUserPermissions(8L, 2, null, false)).thenReturn(List.of(action.permission()));
            assertTrue(controller.checkPermission(8L, 2, action.path(), 0, null,
                    action.method()).isSuccess(), action.toString());
            when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of(action.permission()));
            assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, action.path(), 0, 77L,
                    action.method()).getCode(), action.toString());
        }
        when(service.listUserPermissions(8L, 2, null, false)).thenReturn(List.of("application:review", "aftersale:arbitrate", "review:audit"));
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 2, "/p/shop_applications/123/delete", 0, null, 2).getCode());
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 2, "/p/aftersales/123/review", 0, null, 2).getCode());
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 2, "/p/review-reports/123", 0, null, 2).getCode());
    }

    @Test
    void managementFamiliesDenyUnknownMethodsAndUnimplementedActions() {
        when(service.listUserPermissions(8L,1,77L,false)).thenReturn(List.of("aftersale:read","aftersale:review","review:read","review:reply","shop:write","refund:retry"));
        for(String path:List.of("/m/aftersales/123/review","/m/aftersales/123/delete","/m/reviews/123/review","/m/refunds/123/retry","/m/return-address/123"))
            assertEquals("FORBIDDEN",controller.checkPermission(8L,1,path,0,77L,4).getCode());
        when(service.listUserPermissions(8L,2,null,false)).thenReturn(List.of("review:audit"));
        assertEquals("FORBIDDEN",controller.checkPermission(8L,2,"/p/reviews/123/reply",0,null,2).getCode());
        assertEquals("FORBIDDEN",controller.checkPermission(8L,2,"/p/aftersales/page",0,null,1).getCode());
    }

    @Test
    void merchantRefundReadCannotInheritRetryOrConsumerAccess() {
        when(service.listUserPermissions(8L,1,77L,false)).thenReturn(List.of("refund:retry"));
        assertEquals("FORBIDDEN",controller.checkPermission(8L,1,"/m/refunds/123",0,77L,1).getCode());
        when(service.listUserPermissions(8L,1,77L,false)).thenReturn(List.of("aftersale:read"));
        assertEquals("FORBIDDEN",controller.checkPermission(8L,1,"/m/refunds/123/retry",0,77L,2).getCode());
        assertEquals("FORBIDDEN",controller.checkPermission(8L,1,"/m/refunds/123",0,77L,2).getCode());
        when(service.listUserPermissions(8L,0,null,false)).thenReturn(List.of("aftersale:read"));
        assertEquals("FORBIDDEN",controller.checkPermission(8L,0,"/m/refunds/123",0,null,1).getCode());
    }

    @Test
    void explicitlyGrantedMerchantPermissionIsAccepted() {
        UriPermissionBO mapping = new UriPermissionBO();
        mapping.setUri("/m/inventory/**"); mapping.setMethod(1); mapping.setPermission("inventory:read");
        when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of("inventory:read"));
        when(service.listUriPermissionInfo(1)).thenReturn(List.of(mapping));

        ServerResponseEntity<Boolean> result = controller.checkPermission(8L, 1,
                "/m/inventory/page", 0, 77L, 1);

        assertTrue(result.isSuccess());
        assertTrue(result.getData());
    }

    @Test
    void roleListAndRoleAdministrationUseDifferentPermissionCodes() {
        when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of("role:read"));

        ServerResponseEntity<Boolean> list = controller.checkPermission(8L, 1,
                "/mall4cloud_rbac/role/list", 0, 77L, 1);
        ServerResponseEntity<Boolean> page = controller.checkPermission(8L, 1,
                "/mall4cloud_rbac/role/page", 0, 77L, 1);
        ServerResponseEntity<Boolean> save = controller.checkPermission(8L, 1,
                "/mall4cloud_rbac/role", 0, 77L, 2);

        assertTrue(list.isSuccess());
        assertEquals("FORBIDDEN", page.getCode());
        assertEquals("FORBIDDEN", save.getCode());
    }

    @Test
    void roleWriteDeleteAndMenuManagementAreDeniedWithoutTheirExactGrant() {
        when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of("adm-role:write"));

        ServerResponseEntity<Boolean> update = controller.checkPermission(8L, 1,
                "/role", 0, 77L, 3);
        ServerResponseEntity<Boolean> delete = controller.checkPermission(8L, 1,
                "/role", 0, 77L, 4);
        ServerResponseEntity<Boolean> menu = controller.checkPermission(8L, 1,
                "/menu/page", 0, 77L, 1);

        assertTrue(update.isSuccess());
        assertEquals("FORBIDDEN", delete.getCode());
        assertEquals("FORBIDDEN", menu.getCode());
    }

    @Test
    void menuAndResourceAdministrationUseExactPlatformPermissionsAndScopedRolePickers() {
        when(service.listUserPermissions(8L, 2, null, false)).thenReturn(List.of("p-menu:read"));
        assertTrue(controller.checkPermission(8L, 2, "/mall4cloud_rbac/menu/page", 0, null, 1).isSuccess());
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 2, "/menu", 0, null, 2).getCode());
        when(service.listUserPermissions(8L, 2, null, false)).thenReturn(List.of("p-menu:write"));
        assertTrue(controller.checkPermission(8L, 2, "/menu", 0, null, 2).isSuccess());
        assertTrue(controller.checkPermission(8L, 2, "/menu", 0, null, 3).isSuccess());
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 2, "/menu", 0, null, 4).getCode());
        when(service.listUserPermissions(8L, 2, null, false)).thenReturn(List.of("p-menu:delete"));
        assertTrue(controller.checkPermission(8L, 2, "/menu", 0, null, 4).isSuccess());

        when(service.listUserPermissions(8L, 2, null, false)).thenReturn(List.of("p-resource:read"));
        assertTrue(controller.checkPermission(8L, 2, "/menu_permission/page", 0, null, 1).isSuccess());
        when(service.listUserPermissions(8L, 2, null, false)).thenReturn(List.of("p-resource:write"));
        assertTrue(controller.checkPermission(8L, 2, "/menu_permission", 0, null, 2).isSuccess());
        assertTrue(controller.checkPermission(8L, 2, "/menu_permission", 0, null, 3).isSuccess());
        when(service.listUserPermissions(8L, 2, null, false)).thenReturn(List.of("p-resource:delete"));
        assertTrue(controller.checkPermission(8L, 2, "/menu_permission", 0, null, 4).isSuccess());

        when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of("role:write"));
        assertTrue(controller.checkPermission(8L, 1, "/menu/list_with_permissions", 0, 77L, 1).isSuccess());
        assertTrue(controller.checkPermission(8L, 1, "/menu_permission/list_by_menu", 0, 77L, 1).isSuccess());
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, "/menu/page", 0, 77L, 1).getCode());
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, "/menu_permission/page", 0, 77L, 1).getCode());
    }

    @Test
    void menuSelfReadsAreAuthenticatedAndUnknownRbacRoutesStayClosed() {
        when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of());
        for (String path : List.of("/menu/route", "/mall4cloud_rbac/menu/list_menu_ids", "/menu_permission/list")) {
            assertTrue(controller.checkPermission(8L, 1, path, 0, 77L, 1).isSuccess(), path);
        }
        when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of("p-menu:read", "p-menu:write",
                "p-menu:delete", "p-resource:read", "p-resource:write", "p-resource:delete", "role:write"));
        for (var action : List.of(
                new Object[]{"/menu/route/another", 1}, new Object[]{"/menu/page", 5},
                new Object[]{"/menu_permission/list_by_menu", 2}, new Object[]{"/menu_permission/999", 1})) {
            assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, (String) action[0], 0, 77L,
                    (Integer) action[1]).getCode());
        }
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 0, "/menu/route", 0, null, 1).getCode());
    }

    @Test
    void consumerOrdersAreTheOnlyConsumerExceptionUnderPlatformPrefix() {
        assertTrue(controller.checkPermission(80L, 0,
                "/mall4cloud_order/p/myOrder/search_order", 0, null, 1).isSuccess());
        assertEquals("FORBIDDEN", controller.checkPermission(81L, 1,
                "/mall4cloud_order/p/myOrder/search_order", 0, 77L, 1).getCode());
        assertEquals("FORBIDDEN", controller.checkPermission(82L, 2,
                "/mall4cloud_order/p/myOrder/search_order", 0, null, 1).getCode());
        verifyNoInteractions(service);
    }

    @Test
    void unmappedManagementNamespacesAreDeniedByDefault() {
        when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(List.of());
        when(service.listUriPermissionInfo(1)).thenReturn(List.of());
        when(service.listUserPermissions(9L, 2, null, false)).thenReturn(List.of());
        when(service.listUriPermissionInfo(2)).thenReturn(List.of());

        assertEquals("FORBIDDEN", controller.checkPermission(8L, 1,
                "/mall4cloud_multishop/m/unregistered", 0, 77L, 1).getCode());
        assertEquals("FORBIDDEN", controller.checkPermission(9L, 2,
                "/mall4cloud_platform/p/unregistered", 0, null, 1).getCode());
        assertEquals("FORBIDDEN", controller.checkPermission(9L, 2,
                "/mall4cloud_user/admin/unregistered", 0, null, 2).getCode());
    }

    @Test
    void productActionsResolveCanonicalGrantsWithoutLegacyUriMappings() {
        record Action(String uri, int method, int sysType, String permission) { }
        List<Action> actions = List.of(
                new Action("/admin/spu/page", 1, 1, "product:read"),
                new Action("/admin/spu/platform_page", 1, 2, "product:read"),
                new Action("/admin/spu", 1, 1, "product:read"),
                new Action("/admin/spu", 1, 2, "product:read"),
                new Action("/admin/spu", 2, 1, "product:write"),
                new Action("/admin/spu", 3, 1, "product:write"),
                new Action("/admin/spu", 4, 1, "product:delete"),
                new Action("/admin/spu/update_spu_data", 3, 1, "product:write"),
                new Action("/admin/spu/prod_status", 3, 1, "product:publish"),
                new Action("/m/spu/42/submit-review", 2, 1, "product:publish"),
                new Action("/p/spu/reviews/page", 1, 2, "product:review"),
                new Action("/p/spu/42/review", 2, 2, "product:review"),
                new Action("/p/spu/42/offline", 2, 2, "product:offline"));
        for (Action action : actions) {
            Long tenant = action.sysType() == 1 ? 77L : null;
            when(service.listUserPermissions(8L, action.sysType(), tenant, false)).thenReturn(List.of(action.permission()));
            assertTrue(controller.checkPermission(8L, action.sysType(), "/mall4cloud_product" + action.uri(),
                    0, tenant, action.method()).isSuccess(), action.toString());
            when(service.listUserPermissions(8L, action.sysType(), tenant, false)).thenReturn(List.of("unrelated:permission"));
            assertEquals("FORBIDDEN", controller.checkPermission(8L, action.sysType(), action.uri(),
                    0, tenant, action.method()).getCode(), action.toString());
        }
        verify(service, never()).listUriPermissionInfo(anyInt());
    }

    @Test
    void productFamiliesRejectWrongIdentityMethodAndUnmappedRoutesEvenWithAllGrants() {
        List<String> all = List.of("product:read", "product:write", "product:delete", "product:publish", "product:review", "product:offline");
        when(service.listUserPermissions(8L, 1, 77L, false)).thenReturn(all);
        when(service.listUserPermissions(8L, 2, null, false)).thenReturn(all);
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, "/p/spu/42/review", 0, 77L, 2).getCode());
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 2, "/m/spu/42/submit-review", 0, null, 2).getCode());
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 2, "/admin/spu", 0, null, 2).getCode());
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, "/admin/spu/platform_page", 0, 77L, 1).getCode());
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, "/m/spu/42/delete", 0, 77L, 2).getCode());
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 2, "/p/spu/42/review", 0, null, 1).getCode());
        verify(service, never()).listUriPermissionInfo(anyInt());
    }
}
