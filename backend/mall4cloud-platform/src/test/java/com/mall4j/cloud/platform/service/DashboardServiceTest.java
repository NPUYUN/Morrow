package com.mall4j.cloud.platform.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.product.feign.ProductDashboardFeignClient;
import com.mall4j.cloud.api.product.vo.DashboardProductCountsVO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.platform.vo.DashboardKnownCounts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DashboardServiceTest {
    @Mock private ProductDashboardFeignClient productFeignClient;
    @Mock private PermissionFeignClient permissionFeignClient;
    @InjectMocks private DashboardService service;

    @AfterEach
    void clearIdentity() { AuthUserContext.clean(); }

    @Test
    void readsPlatformReviewQueueWithPermissionThenReturnsMissingDomainError() {
        authenticate(SysTypeEnum.PLATFORM.value(), 81L);
        when(permissionFeignClient.checkPermission(81L, 2, "/p/dashboard", 0, null, 1))
                .thenReturn(ServerResponseEntity.success(true));
        DashboardProductCountsVO products = new DashboardProductCountsVO();
        products.setPendingProducts(3L);
        when(productFeignClient.getPlatformProductCounts()).thenReturn(ServerResponseEntity.success(products));

        assertEquals(new DashboardKnownCounts(3), service.collectKnownCounts());
        ApiV1Exception error = assertThrows(ApiV1Exception.class, service::dashboard);
        assertEquals("SERVICE_UNAVAILABLE", error.getCode());
        assertEquals("dataSources", error.getFieldErrors().get(0).field());
        verify(permissionFeignClient, times(2)).checkPermission(81L, 2, "/p/dashboard", 0, null, 1);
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
