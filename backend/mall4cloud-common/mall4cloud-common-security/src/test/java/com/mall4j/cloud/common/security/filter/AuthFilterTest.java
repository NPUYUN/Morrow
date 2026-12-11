package com.mall4j.cloud.common.security.filter;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.auth.feign.TokenFeignClient;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.handler.HttpHandler;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.adapter.AuthConfigAdapter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.FilterChain;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class AuthFilterTest {
    private AuthFilter filter;
    private PermissionFeignClient permissionClient;
    private TokenFeignClient tokenClient;
    private AuthConfigAdapter authConfigAdapter;
    private HttpHandler httpHandler;
    private FeignInsideAuthConfig insideConfig;

    @Test
    void backgroundCheckoutFactsRequireInsideSecretButNoBrowserSession() throws Exception {
        ReflectionTestUtils.setField(filter,"authConfigAdapter",new com.mall4j.cloud.common.security.adapter.DefaultAuthConfigAdapter());
        for(String credential:List.of("","wrong","test-only-secret")) {
            var request=new MockHttpServletRequest("GET","/feign/checkout/payment-groups/by-order");
            if(!credential.isEmpty())request.addHeader("X-Internal-Auth",credential);
            var response=new MockHttpServletResponse();var chain=mock(FilterChain.class);
            filter.doFilter(request,response,chain);
            if(credential.equals("test-only-secret"))verify(chain).doFilter(request,response);
            else verifyNoInteractions(chain);
        }
        verifyNoInteractions(tokenClient,permissionClient);
    }

    @BeforeEach
    void setUp() {
        filter = new AuthFilter();
        permissionClient = mock(PermissionFeignClient.class);
        tokenClient = mock(TokenFeignClient.class);
        authConfigAdapter = mock(AuthConfigAdapter.class);
        httpHandler = mock(HttpHandler.class);
        insideConfig = new FeignInsideAuthConfig();
        insideConfig.setKey("X-Internal-Auth");
        insideConfig.setSecret("test-only-secret");
        insideConfig.setIps(Collections.emptyList());
        ReflectionTestUtils.setField(filter, "permissionFeignClient", permissionClient);
        ReflectionTestUtils.setField(filter, "tokenFeignClient", tokenClient);
        ReflectionTestUtils.setField(filter, "authConfigAdapter", authConfigAdapter);
        ReflectionTestUtils.setField(filter, "httpHandler", httpHandler);
        ReflectionTestUtils.setField(filter, "feignInsideAuthConfig", insideConfig);
    }

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void consumerCannotEnterAdminProductOrPlatformPages() {
        UserInfoInTokenBO consumer = user(SysTypeEnum.ORDINARY.value(), 17L, null);
        assertFalse(filter.checkRbac(consumer, "/mall4cloud_product/admin/sku_stock_lock/page", "GET"));
        assertFalse(filter.checkRbac(consumer, "/mall4cloud_product/a/sku_stock_lock/page", "GET"));
        assertFalse(filter.checkRbac(consumer, "/mall4cloud_product/admin/spu/platform_page", "GET"));
        assertFalse(filter.checkRbac(user(SysTypeEnum.MULTISHOP.value(), 18L, 301L),
                "/mall4cloud_product/admin/sku_stock_lock/page", "GET"));
        verifyNoInteractions(permissionClient);
    }

    @Test
    void consumerTokenIsDeniedByFilterBeforeLegacyLockAndPlatformControllers() throws Exception {
        when(authConfigAdapter.excludePathPatterns()).thenReturn(Collections.emptyList());
        when(tokenClient.checkToken("synthetic-consumer-token"))
                .thenReturn(ServerResponseEntity.success(user(SysTypeEnum.ORDINARY.value(), 17L, null)));

        for (String path : List.of("/mall4cloud_product/a/sku_stock_lock/page",
                "/mall4cloud_product/admin/sku_stock_lock/page",
                "/mall4cloud_product/admin/spu/platform_page")) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            request.addHeader("Authorization", "synthetic-consumer-token");
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, response, chain);

            verifyNoInteractions(chain);
        }

        verifyNoInteractions(permissionClient);
        verify(httpHandler, times(3)).printServerResponseToWeb(any());
    }

    @Test
    void merchantAndPlatformRouteFamiliesAreSeparatedAndTenantIsForwarded() {
        UserInfoInTokenBO merchant = user(SysTypeEnum.MULTISHOP.value(), 21L, 301L);
        UserInfoInTokenBO platform = user(SysTypeEnum.PLATFORM.value(), 22L, null);
        when(permissionClient.checkPermission(21L, 1, "/mall4cloud_product/m/inventory/page", 0,
                301L, 1)).thenReturn(ServerResponseEntity.success(Boolean.TRUE));

        assertTrue(filter.checkRbac(merchant, "/mall4cloud_product/m/inventory/page", "GET"));
        assertFalse(filter.checkRbac(merchant, "/mall4cloud_product/platform/brand/page", "GET"));
        assertFalse(filter.checkRbac(platform, "/mall4cloud_product/m/inventory/page", "GET"));
        assertFalse(filter.checkRbac(user(SysTypeEnum.MULTISHOP.value(), 21L, null),
                "/mall4cloud_product/m/inventory/page", "GET"));
        verify(permissionClient).checkPermission(21L, 1, "/mall4cloud_product/m/inventory/page", 0,
                301L, 1);
    }

    @Test
    void consumerAndMerchantCannotEnterUnprefixedPlatformStaffAndConfigurationRoutes() {
        for (Integer sysType : List.of(SysTypeEnum.ORDINARY.value(), SysTypeEnum.MULTISHOP.value())) {
            UserInfoInTokenBO identity = user(sysType, 21L, sysType == 1 ? 301L : null);
            for (String uri : List.of("/sys_user/info", "/sys_user/page", "/sys_user/account",
                    "/sys_config/info/payment", "/sys_config/save",
                    "/mall4cloud_platform/sys_user/info", "/mall4cloud_platform/sys_user/page",
                    "/mall4cloud_platform/sys_config/info/payment")) {
                assertFalse(filter.checkRbac(identity, uri, "GET"));
            }
        }
        verifyNoInteractions(permissionClient);
    }

    @Test
    void platformStaffProfileAccessStillUsesItsPlatformIdentity() {
        UserInfoInTokenBO platform = user(SysTypeEnum.PLATFORM.value(), 22L, null);
        when(permissionClient.checkPermission(22L, 2, "/sys_user/info", 0, null, 1))
                .thenReturn(ServerResponseEntity.success(Boolean.TRUE));

        assertTrue(filter.checkRbac(platform, "/sys_user/info", "GET"));
        verify(permissionClient).checkPermission(22L, 2, "/sys_user/info", 0, null, 1);
    }

    @Test
    void everyAuthenticatedSystemCanManageItsOwnSessionWithoutMenuPermissions() throws Exception {
        when(authConfigAdapter.excludePathPatterns()).thenReturn(Collections.emptyList());
        for (int sysType : List.of(0, 1, 2)) {
            String token = "synthetic-session-token-" + sysType;
            when(tokenClient.checkToken(token)).thenReturn(ServerResponseEntity.success(
                    user(sysType, 17L + sysType, sysType == 1 ? 301L : null)));
            for (String path : List.of("/login_out", "/mall4cloud_auth/login_out",
                    "/update_password", "/mall4cloud_auth/update_password")) {
                MockHttpServletRequest request = new MockHttpServletRequest(
                        path.endsWith("login_out") ? "POST" : "PUT", path);
                request.addHeader("Authorization", token);
                MockHttpServletResponse response = new MockHttpServletResponse();
                FilterChain chain = mock(FilterChain.class);

                filter.doFilter(request, response, chain);

                verify(chain).doFilter(request, response);
            }
        }
        verifyNoInteractions(permissionClient, httpHandler);
    }

    @Test
    void ownSessionRoutesStillRejectMissingAndInvalidSessions() throws Exception {
        when(authConfigAdapter.excludePathPatterns()).thenReturn(Collections.emptyList());
        MockHttpServletRequest missing = new MockHttpServletRequest("POST", "/login_out");
        FilterChain missingChain = mock(FilterChain.class);
        filter.doFilter(missing, new MockHttpServletResponse(), missingChain);

        MockHttpServletRequest invalid = new MockHttpServletRequest("POST", "/login_out");
        invalid.addHeader("Authorization", "invalid-session-token");
        when(tokenClient.checkToken("invalid-session-token"))
                .thenReturn(ServerResponseEntity.showFailMsg("invalid session"));
        FilterChain invalidChain = mock(FilterChain.class);
        filter.doFilter(invalid, new MockHttpServletResponse(), invalidChain);

        verifyNoInteractions(missingChain, invalidChain, permissionClient);
        verify(httpHandler, times(2)).printServerResponseToWeb(any());
    }

    @Test
    void emptyTokenServiceReplyIsRejectedBeforeReachingBusinessCode() throws Exception {
        when(authConfigAdapter.excludePathPatterns()).thenReturn(Collections.emptyList());
        for (String value : List.of("missing-envelope", "empty-identity")) {
            when(tokenClient.checkToken(value)).thenReturn(value.equals("missing-envelope") ? null : ServerResponseEntity.success(null));
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login_out");
            request.addHeader("Authorization", value);
            FilterChain chain = mock(FilterChain.class);
            filter.doFilter(request, new MockHttpServletResponse(), chain);
            verifyNoInteractions(chain);
        }
        verifyNoInteractions(permissionClient);
        verify(httpHandler, times(2)).printServerResponseToWeb(any());
    }

    @Test
    void sessionPermissionExceptionDoesNotAllowOtherMethodsOrNestedManagementRoutes() {
        UserInfoInTokenBO platform = user(SysTypeEnum.PLATFORM.value(), 22L, null);
        when(permissionClient.checkPermission(anyLong(), anyInt(), anyString(), anyInt(), isNull(), anyInt()))
                .thenReturn(ServerResponseEntity.success(Boolean.FALSE));

        assertFalse(filter.checkRbac(platform, "/login_out", "DELETE"));
        assertFalse(filter.checkRbac(platform, "/update_password", "POST"));
        assertFalse(filter.checkRbac(platform, "/admin/login_out", "POST"));
        assertFalse(filter.checkRbac(platform, "/mall4cloud_auth/admin/update_password", "PUT"));
        verify(permissionClient, times(4))
                .checkPermission(anyLong(), anyInt(), anyString(), anyInt(), isNull(), anyInt());
    }

    @Test
    void internalRoutesRequireTheConfiguredSecretBeforeAllowPathMatching() throws Exception {
        when(authConfigAdapter.excludePathPatterns()).thenReturn(List.of("/feign/insider/**"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/feign/insider/skuStockLock/consume");
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Internal-Auth", "test-only-secret");
        request.addHeader("X-Forwarded-For", "10.0.0.2");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        insideConfig.setIps(List.of("10.0.0.2"));
        filter.doFilter(request, response, chain);
        verifyNoInteractions(chain);

        insideConfig.setIps(Collections.emptyList());
        FilterChain acceptedChain = mock(FilterChain.class);
        filter.doFilter(request, response, acceptedChain);
        verify(acceptedChain).doFilter(request, response);

        MockHttpServletRequest forged = new MockHttpServletRequest("POST", "/feign/insider/skuStockLock/consume");
        MockHttpServletResponse rejectedResponse = new MockHttpServletResponse();
        FilterChain rejectedChain = mock(FilterChain.class);
        filter.doFilter(forged, rejectedResponse, rejectedChain);
        verifyNoInteractions(rejectedChain);
        verify(httpHandler, times(2)).printServerResponseToWeb(any());
    }

    @Test
    void browserCannotCallInternalDashboardCountRoutesWithoutServiceSecret() throws Exception {
        when(authConfigAdapter.excludePathPatterns()).thenReturn(List.of("/feign/insider/**"));
        for (String path : List.of(
                "/feign/insider/dashboard/orders/merchant/301",
                "/feign/insider/dashboard/products/merchant/301",
                "/feign/insider/dashboard/products/platform")) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, response, chain);

            verifyNoInteractions(chain);
        }
        verifyNoInteractions(tokenClient, permissionClient);
        verify(httpHandler, times(3)).printServerResponseToWeb(any());
    }

    @Test
    void ambiguousPathsAreRejectedBeforePublicExclusions() throws Exception {
        when(authConfigAdapter.excludePathPatterns()).thenReturn(List.of("/**"));
        for (String path : List.of("/admin;parameter/spu/platform_page", "/admin%3Bparameter/spu/platform_page",
                "/feign;parameter/insider/skuStockLock/consume", "/admin%253bparameter/spu/platform_page",
                "/a/../admin/spu/platform_page", "/admin%5cspu/platform_page", "/admin//spu/platform_page")) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            FilterChain chain = mock(FilterChain.class);
            filter.doFilter(request, new MockHttpServletResponse(), chain);
            verifyNoInteractions(chain);
        }
        verifyNoInteractions(tokenClient, permissionClient);
        verify(httpHandler, times(7)).printServerResponseToWeb(any());
    }

    @Test
    void encodedRouteNamesUseTheSameRoleBoundaryAsMvc() {
        UserInfoInTokenBO consumer = user(SysTypeEnum.ORDINARY.value(), 17L, null);
        assertFalse(filter.checkRbac(consumer, "/%61dmin/spu/platform_page", "GET"));
        assertFalse(filter.checkRbac(consumer, "/%6d/inventory/page", "GET"));
        assertTrue(filter.checkRbac(consumer, "/%61/shop_cart/info", "GET"));
        verifyNoInteractions(permissionClient);
    }

    private UserInfoInTokenBO user(Integer sysType, Long userId, Long tenantId) {
        UserInfoInTokenBO user = new UserInfoInTokenBO();
        user.setSysType(sysType); user.setUserId(userId); user.setTenantId(tenantId); user.setIsAdmin(0);
        return user;
    }
    @Test void publicReadUsesValidatedIdentityOnlyForTheCurrentRequest() throws Exception {
        when(authConfigAdapter.excludePathPatterns()).thenReturn(List.of("/**/ua/**"));
        var identity=user(0,17L,null);when(tokenClient.checkToken("consumer-session")).thenReturn(ServerResponseEntity.success(identity));
        var request=new MockHttpServletRequest("GET","/ua/spu/prod_info");request.addHeader("Authorization","consumer-session");var response=new MockHttpServletResponse();
        FilterChain chain=(req,resp)->org.junit.jupiter.api.Assertions.assertSame(identity,com.mall4j.cloud.common.security.AuthUserContext.get());
        filter.doFilter(request,response,chain);
        org.junit.jupiter.api.Assertions.assertNull(com.mall4j.cloud.common.security.AuthUserContext.get());org.junit.jupiter.api.Assertions.assertEquals("private, no-store",response.getHeader("Cache-Control"));verifyNoInteractions(permissionClient);
        var anonymous=new MockHttpServletRequest("GET","/ua/spu/prod_info");filter.doFilter(anonymous,new MockHttpServletResponse(),(req,resp)->org.junit.jupiter.api.Assertions.assertNull(com.mall4j.cloud.common.security.AuthUserContext.get()));
    }
}
