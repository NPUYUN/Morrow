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
}
