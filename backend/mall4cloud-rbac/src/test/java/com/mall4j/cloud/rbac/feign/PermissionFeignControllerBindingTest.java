package com.mall4j.cloud.rbac.feign;

import com.mall4j.cloud.api.rbac.bo.UriPermissionBO;
import com.mall4j.cloud.common.constant.Auth;
import com.mall4j.cloud.rbac.service.MenuPermissionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Exercise MVC request binding: direct Java calls cannot detect a required query parameter. */
class PermissionFeignControllerBindingTest {
    private MenuPermissionService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(MenuPermissionService.class);
        PermissionFeignController controller = new PermissionFeignController();
        ReflectionTestUtils.setField(controller, "menuPermissionService", service);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void platformWithDashboardGrantCanOmitTenant() throws Exception {
        when(service.listUserPermissions(81L, 2, null, false)).thenReturn(List.of("dashboard:read"));
        when(service.listUriPermissionInfo(2)).thenReturn(List.of(platformDashboard()));

        mvc.perform(get(Auth.CHECK_RBAC_URI)
                        .param("userId", "81").param("sysType", "2")
                        .param("uri", "/p/dashboard").param("isAdmin", "0").param("method", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("00000"))
                .andExpect(jsonPath("$.data").value(true));

        verify(service).listUserPermissions(81L, 2, null, false);
    }

    @Test
    void platformWithoutDashboardGrantReturnsInternalForbidden() throws Exception {
        when(service.listUserPermissions(81L, 2, null, false)).thenReturn(List.of());
        when(service.listUriPermissionInfo(2)).thenReturn(List.of(platformDashboard()));

        // Internal Feign replies keep HTTP 200 and the rejection code; the public
        // authorization filter turns this result into the external HTTP 403.
        mvc.perform(get(Auth.CHECK_RBAC_URI)
                        .param("userId", "81").param("sysType", "2")
                        .param("uri", "/p/dashboard").param("isAdmin", "0").param("method", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void merchantWithoutTenantCannotUseLegacyUnmappedRouteFallback() throws Exception {
        mvc.perform(get(Auth.CHECK_RBAC_URI)
                        .param("userId", "21").param("sysType", "1")
                        .param("uri", "/legacy/read").param("isAdmin", "0").param("method", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        verifyNoInteractions(service);
    }

    @Test
    void merchantWithZeroTenantIsRejectedBeforeLegacyFallback() throws Exception {
        mvc.perform(get(Auth.CHECK_RBAC_URI)
                        .param("userId", "21").param("sysType", "1").param("tenantId", "0")
                        .param("uri", "/legacy/read").param("isAdmin", "0").param("method", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        verifyNoInteractions(service);
    }

    @Test
    void dashboardOnlyPlatformCannotReadStaffAccountsOrConfigurationWithoutMappings() throws Exception {
        when(service.listUserPermissions(81L, 2, null, false)).thenReturn(List.of("dashboard:read"));
        when(service.listUriPermissionInfo(2)).thenReturn(List.of(platformDashboard()));

        for (String uri : List.of("/sys_user/page", "/sys_user", "/sys_user/account",
                "/sys_config/info/payment", "/sys_config/save",
                "/mall4cloud_platform/sys_user/page", "/mall4cloud_platform/sys_config/info/payment")) {
            mvc.perform(get(Auth.CHECK_RBAC_URI)
                            .param("userId", "81").param("sysType", "2")
                            .param("uri", uri).param("isAdmin", "0")
                            .param("method", uri.endsWith("/save") ? "2" : "1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
    }

    @Test
    void platformCanReadOnlyItsExactOwnProfileEndpointWithoutManagementGrants() throws Exception {
        for (String uri : List.of("/sys_user/info", "/mall4cloud_platform/sys_user/info")) {
            mvc.perform(get(Auth.CHECK_RBAC_URI)
                            .param("userId", "81").param("sysType", "2")
                            .param("uri", uri).param("isAdmin", "0").param("method", "1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("00000"))
                    .andExpect(jsonPath("$.data").value(true));
        }
        verifyNoInteractions(service);
    }

    @Test
    void ownProfileExceptionDoesNotCoverOtherMethodsOrNestedEndpoints() throws Exception {
        when(service.listUserPermissions(81L, 2, null, false)).thenReturn(List.of("dashboard:read"));
        when(service.listUriPermissionInfo(2)).thenReturn(List.of(platformDashboard()));

        mvc.perform(get(Auth.CHECK_RBAC_URI)
                        .param("userId", "81").param("sysType", "2")
                        .param("uri", "/sys_user/info").param("isAdmin", "0").param("method", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get(Auth.CHECK_RBAC_URI)
                        .param("userId", "81").param("sysType", "2")
                        .param("uri", "/sys_user/info/details").param("isAdmin", "0").param("method", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void consumerAndMerchantCannotUsePlatformProfileExceptionOrManagementRoutes() throws Exception {
        for (String sysType : List.of("0", "1")) {
            for (String uri : List.of("/sys_user/info", "/mall4cloud_platform/sys_user/info",
                    "/sys_user/page", "/sys_user/account", "/sys_config/info/payment")) {
                mvc.perform(get(Auth.CHECK_RBAC_URI)
                                .param("userId", "21").param("sysType", sysType).param("tenantId", "301")
                                .param("uri", uri).param("isAdmin", "0").param("method", "1"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            }
        }
        verifyNoInteractions(service);
    }

    @Test
    void explicitPlatformStaffReadGrantStillWorks() throws Exception {
        UriPermissionBO staffRead = new UriPermissionBO();
        staffRead.setUri("/sys_user/page");
        staffRead.setMethod(1);
        staffRead.setPermission("system:user:read");
        when(service.listUserPermissions(81L, 2, null, false)).thenReturn(List.of("system:user:read"));
        when(service.listUriPermissionInfo(2)).thenReturn(List.of(staffRead));

        mvc.perform(get(Auth.CHECK_RBAC_URI)
                        .param("userId", "81").param("sysType", "2")
                        .param("uri", "/sys_user/page").param("isAdmin", "0").param("method", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("00000"))
                .andExpect(jsonPath("$.data").value(true));
    }

    private UriPermissionBO platformDashboard() {
        UriPermissionBO mapping = new UriPermissionBO();
        mapping.setUri("/p/dashboard");
        mapping.setMethod(1);
        mapping.setPermission("dashboard:read");
        return mapping;
    }
}
