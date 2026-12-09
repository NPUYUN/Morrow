package com.mall4j.cloud.rbac.controller;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.rbac.model.Menu;
import com.mall4j.cloud.rbac.service.MenuPermissionService;
import com.mall4j.cloud.rbac.service.MenuService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MenuControllerIdentityTest {
    private MenuService menus;
    private MenuPermissionService permissions;
    private MenuController controller;

    @BeforeEach
    void setUp() {
        menus = mock(MenuService.class);
        permissions = mock(MenuPermissionService.class);
        controller = new MenuController();
        ReflectionTestUtils.setField(controller, "menuService", menus);
        ReflectionTestUtils.setField(controller, "menuPermissionService", permissions);
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(8001L);
        identity.setSysType(1);
        identity.setTenantId(7001L);
        identity.setIsAdmin(0);
        AuthUserContext.set(identity);
    }

    @AfterEach
    void clean() { AuthUserContext.clean(); }

    @Test
    void clientCannotSelectAnotherIdentityMenuScope() {
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class,
                () -> controller.route(2)).getCode());
        verifyNoInteractions(menus, permissions);
    }

    @Test
    void routeUsesTokenScopeAndOnlyReturnsPermissionEligibleMenus() {
        when(permissions.listUserPermissions(8001L, 1, 7001L, false)).thenReturn(List.of("order:read"));
        Menu permitted = menu(101L, "order:read");
        Menu forbidden = menu(102L, "member:write");
        Menu publicParent = menu(103L, null);
        when(menus.listBySysType(1)).thenReturn(List.of(permitted, forbidden, publicParent));

        var result = controller.route(null);

        assertEquals(2, result.getData().size());
        assertEquals(List.of(101L, 103L), result.getData().stream().map(r -> r.getId()).toList());
        verify(menus).listBySysType(1);
        verify(menus, never()).listBySysType(2);
    }

    @Test
    void visibleMenuIdsAreScopedByTokenTenantAndIdentityType() {
        when(menus.listMenuIds(8001L, 1, 7001L)).thenReturn(List.of(101L));
        var result = controller.listMenuIds();
        assertEquals(List.of(101L), result.getData());
        verify(menus).listMenuIds(8001L, 1, 7001L);
        verify(menus, never()).listMenuIds(8001L, 2, null);
    }

    private Menu menu(Long id, String permission) {
        Menu menu = new Menu();
        menu.setMenuId(id);
        menu.setPermission(permission);
        menu.setName("Route" + id);
        menu.setPath("/r" + id);
        menu.setComponent("layout");
        menu.setTitle("Route " + id);
        return menu;
    }
}
