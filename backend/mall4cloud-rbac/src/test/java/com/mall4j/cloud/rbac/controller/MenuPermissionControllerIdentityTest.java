package com.mall4j.cloud.rbac.controller;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.rbac.service.MenuPermissionService;
import com.mall4j.cloud.rbac.vo.MenuPermissionVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MenuPermissionControllerIdentityTest {
    private MenuPermissionService service;
    private MenuPermissionController controller;

    @BeforeEach
    void setUp() {
        service = mock(MenuPermissionService.class);
        controller = new MenuPermissionController();
        ReflectionTestUtils.setField(controller, "menuPermissionService", service);
    }

    @AfterEach
    void clearIdentity() { AuthUserContext.clean(); }

    @Test
    void consumerCannotReadManagementResourceCatalog() {
        setIdentity(0, 50L, null);
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class,
                () -> controller.getByMenuPermissionId(10L)).getCode());
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class,
                () -> controller.pagePermissions(null, null)).getCode());
        verifyNoInteractions(service);
    }

    @Test
    void merchantMenuResourcePickerUsesTokenScope() {
        setIdentity(1, 51L, 701L);
        when(service.listByMenuId(12L, 1)).thenReturn(List.of(new MenuPermissionVO()));

        var result = controller.listByMenuId(12L);

        assertTrue(result.isSuccess());
        verify(service).listByMenuId(12L, 1);
        verify(service, never()).listByMenuId(12L, 2);
    }

    @Test
    void platformManagementRequiresPlatformTokenAndRootTenant() {
        setIdentity(2, 52L, 900L);
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class,
                () -> controller.getByMenuPermissionId(10L)).getCode());
        verifyNoInteractions(service);
    }

    private void setIdentity(int sysType, long userId, Long tenantId) {
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setSysType(sysType);
        identity.setUserId(userId);
        identity.setTenantId(tenantId);
        identity.setIsAdmin(0);
        AuthUserContext.set(identity);
    }
}
