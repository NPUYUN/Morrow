package com.mall4j.cloud.platform.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.product.feign.ProductDashboardFeignClient;
import com.mall4j.cloud.api.product.vo.DashboardProductCountsVO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.api.order.feign.WorkbenchOrderFeignClient;
import com.mall4j.cloud.api.product.feign.WorkbenchProductFeignClient;
import com.mall4j.cloud.api.multishop.feign.WorkbenchApplicationFeignClient;
import com.mall4j.cloud.platform.vo.DashboardKnownCounts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DashboardServiceTest {
    @Mock private ProductDashboardFeignClient productFeignClient;
    @Mock private PermissionFeignClient permissionFeignClient;
    @Mock private BusinessAccess dashboardAccess;
    @Mock private WorkbenchOrderFeignClient workbenchOrders;
    @Mock private WorkbenchProductFeignClient workbenchProducts;
    @Mock private WorkbenchApplicationFeignClient workbenchApplications;
    @InjectMocks private DashboardService service;

    @AfterEach
    void clearIdentity() { AuthUserContext.clean(); }

    @Test
    void legacyQueueReadStillRequiresExplicitPermission() {
        authenticate(SysTypeEnum.PLATFORM.value(), 81L);
        when(permissionFeignClient.checkPermission(81L, 2, "/p/dashboard", 0, null, 1))
                .thenReturn(ServerResponseEntity.success(true));
        DashboardProductCountsVO products = new DashboardProductCountsVO();
        products.setPendingProducts(3L);
        when(productFeignClient.getPlatformProductCounts()).thenReturn(ServerResponseEntity.success(products));

        assertEquals(new DashboardKnownCounts(3), service.collectKnownCounts());
        verify(permissionFeignClient).checkPermission(81L, 2, "/p/dashboard", 0, null, 1);
    }

    @Test
    void completeDashboardKeepsOnlyActualConfirmedSources() {
        when(workbenchOrders.facts(0)).thenReturn(ServerResponseEntity.success(Map.of(
                "pendingOrders", 4L, "pendingAftersales", 2L, "recentOrders", List.of())));
        when(workbenchProducts.facts(0)).thenReturn(ServerResponseEntity.success(Map.of("pendingProducts", 3L, "unrepliedReviews", 1L)));
        var application = Map.<String,Object>of("applicationId", "25", "shopName", "actual shop");
        when(workbenchApplications.facts()).thenReturn(ServerResponseEntity.success(Map.of(
                "pendingApplications", 5L, "recentApplications", List.of(application))));

        when(dashboardAccess.canRead(2, "/mall4cloud_multishop/p/shop_applications/page")).thenReturn(true);
        Map<?,?> data = (Map<?,?>)service.dashboard();

        assertEquals(4, data.get("pendingOrders"));
        assertEquals(2, data.get("pendingAftersales"));
        assertEquals(3, data.get("pendingProducts"));
        assertEquals(1, data.get("unrepliedReviews"));
        assertEquals(5, data.get("pendingApplications"));
        assertEquals(List.of(application), data.get("recentApplications"));
        java.time.Instant.parse((String)data.get("generatedAt"));
        verify(dashboardAccess).require(2, "/p/dashboard", 1);
        when(dashboardAccess.canRead(2, "/mall4cloud_multishop/p/shop_applications/page")).thenReturn(false);
        var restricted = (Map<?,?>)service.dashboard();
        assertEquals(List.of(), restricted.get("recentApplications"));
        assertEquals(5, restricted.get("pendingApplications"));
    }

    @Test
    void unauthorizedDashboardNeverReadsBusinessSources() {
        when(dashboardAccess.require(2, "/p/dashboard", 1)).thenThrow(ApiV1Exception.rejected("FORBIDDEN"));
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class, service::dashboard).getCode());
        verifyNoInteractions(workbenchOrders, workbenchProducts, workbenchApplications);
    }

    @Test
    void upstreamFailureIsUnavailableRatherThanAnEmptySuccessOrUnhandled500() {
        when(workbenchOrders.facts(0)).thenThrow(new IllegalStateException("transport failed"));
        ApiV1Exception failure = assertThrows(ApiV1Exception.class, service::dashboard);
        assertEquals("SERVICE_UNAVAILABLE", failure.getCode());
        assertEquals("orders", failure.getFieldErrors().get(0).field());
        verifyNoInteractions(workbenchProducts, workbenchApplications);
    }

    @Test
    void missingOrInvalidFactCannotBecomeAZeroCounter() {
        when(workbenchProducts.facts(0)).thenReturn(ServerResponseEntity.success(Map.of("pendingProducts", 3L, "unrepliedReviews", 1L)));
        when(workbenchApplications.facts()).thenReturn(ServerResponseEntity.success(Map.of("pendingApplications", 5L, "recentApplications", List.of())));
        for (Object invalid : List.of(-1L, 1.5, "1", (long)Integer.MAX_VALUE + 1)) {
            when(workbenchOrders.facts(0)).thenReturn(ServerResponseEntity.success(Map.of("pendingOrders", invalid,
                    "pendingAftersales", 2L, "recentOrders", List.of())));
            assertEquals("SERVICE_UNAVAILABLE", assertThrows(ApiV1Exception.class, service::dashboard).getCode());
        }
        when(workbenchOrders.facts(0)).thenReturn(ServerResponseEntity.success(Map.of("pendingAftersales", 2L, "recentOrders", List.of())));
        assertEquals("SERVICE_UNAVAILABLE", assertThrows(ApiV1Exception.class, service::dashboard).getCode());
    }

    @Test
    void rejectsConsumerMerchantAndPlatformWithoutExplicitPermission() {
        authenticate(SysTypeEnum.ORDINARY.value(), 19L);
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class, service::collectKnownCounts).getCode());
        verifyNoInteractions(permissionFeignClient, productFeignClient);

        authenticate(SysTypeEnum.PLATFORM.value(), 81L);
        when(permissionFeignClient.checkPermission(81L, 2, "/p/dashboard", 0, null, 1))
                .thenReturn(ServerResponseEntity.success(false));
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class, service::collectKnownCounts).getCode());
        verifyNoInteractions(productFeignClient);
    }

    private void authenticate(Integer sysType, Long userId) {
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setSysType(sysType);
        identity.setUserId(userId);
        identity.setIsAdmin(0);
        AuthUserContext.set(identity);
    }
}
