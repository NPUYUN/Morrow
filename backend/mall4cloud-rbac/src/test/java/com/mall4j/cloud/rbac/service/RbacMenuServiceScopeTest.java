package com.mall4j.cloud.rbac.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.rbac.mapper.MenuMapper;
import com.mall4j.cloud.rbac.mapper.MenuPermissionMapper;
import com.mall4j.cloud.rbac.service.impl.MenuPermissionServiceImpl;
import com.mall4j.cloud.rbac.service.impl.MenuServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RbacMenuServiceScopeTest {
    private MenuMapper menuMapper;
    private MenuPermissionMapper permissionMapper;
    private MenuServiceImpl menus;
    private MenuPermissionServiceImpl permissions;

    @BeforeEach
    void setUp() {
        menuMapper = mock(MenuMapper.class);
        permissionMapper = mock(MenuPermissionMapper.class);
        menus = new MenuServiceImpl();
        ReflectionTestUtils.setField(menus, "menuMapper", menuMapper);
        permissions = new MenuPermissionServiceImpl();
        ReflectionTestUtils.setField(permissions, "menuPermissionMapper", permissionMapper);
        ReflectionTestUtils.setField(permissions, "menuMapper", menuMapper);
        setIdentity(1, 10L, 700L);
    }

    @AfterEach
    void clearIdentity() { AuthUserContext.clean(); }

    @Test
    void menuReadCannotSwitchToPlatformScope() {
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class,
                () -> menus.listBySysType(2)).getCode());
        verifyNoInteractions(menuMapper);
    }

    @Test
    void menuIdsCannotSwitchTenantEvenWithSameUserId() {
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class,
                () -> menus.listMenuIds(10L, 1, 701L)).getCode());
        verifyNoInteractions(menuMapper);
    }

    @Test
    void merchantCannotReadOrMutatePlatformPermissionRowsThroughService() {
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class,
                () -> permissions.getByMenuPermissionId(20L, 2)).getCode());
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class,
                () -> permissions.deleteById(20L, 2)).getCode());
        verifyNoInteractions(permissionMapper, menuMapper);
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
