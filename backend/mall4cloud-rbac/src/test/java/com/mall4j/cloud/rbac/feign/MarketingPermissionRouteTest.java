package com.mall4j.cloud.rbac.feign;

import com.mall4j.cloud.api.rbac.bo.UriPermissionBO;
import com.mall4j.cloud.rbac.service.MenuPermissionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MarketingPermissionRouteTest {
    private PermissionFeignController controller;
    private MenuPermissionService service;
    private static final List<String> ALL = List.of("m-coupon:read", "m-coupon:write", "m-coupon:delete",
            "p-coupon:read", "p-coupon:write", "p-coupon:delete", "promotion:publish", "promotion:disable", "points:adjust");

    @BeforeEach void setUp() {
        service = mock(MenuPermissionService.class);
        controller = new PermissionFeignController();
        ReflectionTestUtils.setField(controller, "menuPermissionService", service);
        when(service.listUserPermissions(anyLong(), anyInt(), any(), anyBoolean())).thenReturn(ALL);
    }

    @Test void allImplementedCouponActionsUseFrozenPermissionsForTheirOwnService() {
        record Action(String suffix, int method, String permission) { }
        for (int sysType : List.of(1, 2)) {
            String base = sysType == 1 ? "/m/coupons" : "/p/coupons";
            String servicePrefix = sysType == 1 ? "/mall4cloud_multishop" : "/mall4cloud_platform";
            String permission = sysType == 1 ? "m-coupon" : "p-coupon";
            Long tenant = sysType == 1 ? 77L : null;
            List<Action> actions = List.of(new Action("/page", 1, permission + ":read"),
                    new Action("", 1, permission + ":read"), new Action("", 2, permission + ":write"),
                    new Action("", 3, permission + ":write"), new Action("", 4, permission + ":delete"),
                    new Action("/123/publish", 2, "promotion:publish"), new Action("/123/disable", 2, "promotion:disable"));
            for (Action action : actions) {
                when(service.listUserPermissions(8L, sysType, tenant, false)).thenReturn(List.of(action.permission()));
                assertTrue(controller.checkPermission(8L, sysType, base + action.suffix(), 0, tenant, action.method()).isSuccess());
                assertTrue(controller.checkPermission(8L, sysType, servicePrefix + base + action.suffix(), 0, tenant, action.method()).isSuccess());
                when(service.listUserPermissions(8L, sysType, tenant, false)).thenReturn(List.of("unrelated:read"));
                assertDenied(sysType, tenant, servicePrefix + base + action.suffix(), action.method());
            }
        }
    }

    @Test void correctionsRequireTheExactUserServicePostAndGlobalPlatformIdentity() {
        assertTrue(controller.checkPermission(8L, 2, "/mall4cloud_user/p/points/adjustments", 0, null, 2).isSuccess());
        assertTrue(controller.checkPermission(8L, 2, "/p/points/adjustments", 0, 0L, 2).isSuccess());
        assertDenied(2, 99L, "/p/points/adjustments", 2);
        assertDenied(1, 77L, "/p/points/adjustments", 2);
        assertDenied(0, null, "/p/points/adjustments", 2);
        for (int method : List.of(1, 3, 4, 5)) assertDenied(2, null, "/p/points/adjustments", method);
        for (String owner : List.of("platform", "multishop", "order", "payment"))
            assertDenied(2, null, "/mall4cloud_" + owner + "/p/points/adjustments", 2);
    }

    @Test void couponIdentityTenantAndServiceConfusionRemainDeniedEvenWithAllGrants() {
        for (Long tenant : new Long[]{null, 0L, -1L}) assertDenied(1, tenant, "/m/coupons/page", 1);
        assertDenied(2, 77L, "/p/coupons/page", 1);
        assertDenied(2, null, "/m/coupons/page", 1);
        assertDenied(1, 77L, "/p/coupons/page", 1);
        assertDenied(0, null, "/m/coupons/page", 1);
        assertDenied(0, null, "/p/coupons/page", 1);
        for (String owner : List.of("user", "order", "payment", "product", "platform"))
            assertDenied(1, 77L, "/mall4cloud_" + owner + "/m/coupons/page", 1);
        for (String owner : List.of("user", "order", "payment", "product", "multishop"))
            assertDenied(2, null, "/mall4cloud_" + owner + "/p/coupons/page", 1);
    }

    @Test void unknownMethodsAndActionsCannotUseALegacyWildcardGrant() {
        UriPermissionBO legacy = new UriPermissionBO();
        legacy.setUri("/**"); legacy.setMethod(2); legacy.setPermission("promotion:publish");
        when(service.listUriPermissionInfo(anyInt())).thenReturn(List.of(legacy));
        for (String base : List.of("/m/coupons", "/p/coupons")) {
            int type = base.startsWith("/m/") ? 1 : 2;
            Long tenant = type == 1 ? 77L : null;
            for (String suffix : List.of("/123", "/page", "/0/publish", "/123/delete", "/123/publish/extra", "/batch/publish"))
                assertDenied(type, tenant, base + suffix, 2);
            assertDenied(type, tenant, base, 5);
            assertDenied(type, tenant, base + "/123/publish", 1);
            assertDenied(type, tenant, base + "/123/disable", 3);
        }
        assertDenied(2, null, "/p/points/anything", 2);
        verify(service, never()).listUriPermissionInfo(anyInt());
    }

    private void assertDenied(int type, Long tenant, String path, int method) {
        assertEquals("FORBIDDEN", controller.checkPermission(8L, type, path, 0, tenant, method).getCode(), path);
    }
}
