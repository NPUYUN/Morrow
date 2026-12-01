package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.multishop.vo.ShopDetailVO;
import com.mall4j.cloud.api.order.feign.OrderDashboardFeignClient;
import com.mall4j.cloud.api.order.vo.DashboardOrderCountsVO;
import com.mall4j.cloud.api.product.feign.ProductDashboardFeignClient;
import com.mall4j.cloud.api.product.vo.DashboardProductCountsVO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.multishop.mapper.ShopDetailMapper;
import com.mall4j.cloud.multishop.mapper.ShopUserMapper;
import com.mall4j.cloud.multishop.vo.DashboardKnownCounts;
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
    @Mock private ShopUserMapper shopUserMapper;
    @Mock private ShopDetailMapper shopDetailMapper;
    @Mock private OrderDashboardFeignClient orderFeignClient;
    @Mock private ProductDashboardFeignClient productFeignClient;
    @Mock private PermissionFeignClient permissionFeignClient;
    @InjectMocks private DashboardService service;

    @AfterEach
    void clearIdentity() { AuthUserContext.clean(); }

    @Test
    void readsQueuesOnlyForShopResolvedFromIdentityAndFailsFullAggregateWithV1Reason() {
        authenticate(SysTypeEnum.MULTISHOP.value(), 21L, 301L);
        ShopDetailVO shop = new ShopDetailVO();
        shop.setShopId(301L);
        shop.setShopStatus(1);
        when(shopUserMapper.getShopIdByUserId(21L)).thenReturn(301L);
        when(shopDetailMapper.getByShopId(301L)).thenReturn(shop);
        when(permissionFeignClient.checkPermission(21L, 1, "/m/dashboard", 0, 301L, 1))
                .thenReturn(ServerResponseEntity.success(true));
        DashboardOrderCountsVO orders = new DashboardOrderCountsVO();
        orders.setPendingOrders(6L);
        DashboardProductCountsVO products = new DashboardProductCountsVO();
        products.setPendingProducts(2L);
        when(orderFeignClient.getMerchantDashboardOrderCounts(301L)).thenReturn(ServerResponseEntity.success(orders));
        when(productFeignClient.getMerchantProductCounts(301L)).thenReturn(ServerResponseEntity.success(products));

        assertEquals(new DashboardKnownCounts(6, 2), service.collectKnownCounts());
        ApiV1Exception error = assertThrows(ApiV1Exception.class, service::dashboard);

        assertEquals("SERVICE_UNAVAILABLE", error.getCode());
        assertEquals("dataSources", error.getFieldErrors().get(0).field());
        verify(orderFeignClient, times(2)).getMerchantDashboardOrderCounts(301L);
        verify(productFeignClient, times(2)).getMerchantProductCounts(301L);
    }

    @Test
    void rejectsWrongRoleAndTokenTenantThatDoesNotBelongToMerchant() {
        authenticate(SysTypeEnum.ORDINARY.value(), 50L, null);
        ApiV1Exception consumer = assertThrows(ApiV1Exception.class, service::collectKnownCounts);
        assertEquals("FORBIDDEN", consumer.getCode());

        authenticate(SysTypeEnum.MULTISHOP.value(), 21L, 302L);
        when(shopUserMapper.getShopIdByUserId(21L)).thenReturn(301L);
        ApiV1Exception otherShop = assertThrows(ApiV1Exception.class, service::collectKnownCounts);
        assertEquals("FORBIDDEN", otherShop.getCode());
        verifyNoInteractions(orderFeignClient, productFeignClient);
    }

    @Test
    void doesNotTurnShopOwnershipLookupFailureIntoAnEmptyDashboard() {
        authenticate(SysTypeEnum.MULTISHOP.value(), 21L, 301L);
        when(shopUserMapper.getShopIdByUserId(21L)).thenThrow(new IllegalStateException("database unavailable"));

        ApiV1Exception error = assertThrows(ApiV1Exception.class, service::collectKnownCounts);

        assertEquals("SERVICE_UNAVAILABLE", error.getCode());
        assertEquals("identity.shop", error.getFieldErrors().get(0).field());
        verifyNoInteractions(orderFeignClient, productFeignClient);
    }

    private void authenticate(Integer sysType, Long userId, Long tenantId) {
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setSysType(sysType);
        identity.setUserId(userId);
        identity.setTenantId(tenantId);
        identity.setIsAdmin(0);
        AuthUserContext.set(identity);
    }
}
