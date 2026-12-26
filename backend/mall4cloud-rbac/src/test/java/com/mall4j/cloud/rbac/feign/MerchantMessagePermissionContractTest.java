package com.mall4j.cloud.rbac.feign;

import com.mall4j.cloud.rbac.service.MenuPermissionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MerchantMessagePermissionContractTest {
    private PermissionFeignController controller;
    private AtomicReference<List<String>> grants;

    @BeforeEach
    void setUp() {
        grants = new AtomicReference<>(List.of());
        MenuPermissionService permissions = (MenuPermissionService) Proxy.newProxyInstance(
                MenuPermissionService.class.getClassLoader(), new Class<?>[]{MenuPermissionService.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listUserPermissions" -> grants.get();
                    case "listUriPermissionInfo" -> List.of();
                    default -> null;
                });
        controller = new PermissionFeignController();
        ReflectionTestUtils.setField(controller, "menuPermissionService", permissions);
    }

    @Test
    void merchantMessageRoutesRequireOneDomainReadGrantAndNeverAuthorizeOtherRoles() {
        for (String path : List.of("/mall4cloud_order/m/messages/page",
                "/mall4cloud_order/m/messages/unread-count", "/mall4cloud_order/m/messages/read")) {
            int method = path.endsWith("/read") ? 3 : 1;
            grants.set(List.of());
            assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, path, 0, 77L, method).getCode(),
                    path + " must reject grants=" + grants.get());

            grants.set(List.of("order:read"));
            assertTrue(controller.checkPermission(8L, 1, path, 0, 77L, method).isSuccess());
            grants.set(List.of("aftersale:read"));
            assertTrue(controller.checkPermission(8L, 1, path, 0, 77L, method).isSuccess());
            grants.set(List.of("review:read"));
            assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, path, 0, 77L, method).getCode());

            grants.set(List.of("order:read", "aftersale:read"));
            assertEquals("FORBIDDEN", controller.checkPermission(8L, 2, path, 0, null, method).getCode());
            assertEquals("FORBIDDEN", controller.checkPermission(8L, 1, path, 0, null, method).getCode());
        }
        grants.set(List.of("order:read"));
        assertEquals("FORBIDDEN", controller.checkPermission(8L, 1,
                "/mall4cloud_order/m/messages/read", 0, 77L, 2).getCode());
    }
}
