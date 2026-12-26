package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.multishop.vo.ShopDetailVO;
import com.mall4j.cloud.api.order.feign.OrderDashboardFeignClient;
import com.mall4j.cloud.api.order.feign.WorkbenchOrderFeignClient;
import com.mall4j.cloud.api.order.vo.DashboardOrderCountsVO;
import com.mall4j.cloud.api.product.feign.ProductDashboardFeignClient;
import com.mall4j.cloud.api.product.feign.WorkbenchProductFeignClient;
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
import java.util.Map;
import java.util.List;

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
    @Mock private WorkbenchOrderFeignClient workbenchOrders;
    @Mock private WorkbenchProductFeignClient workbenchProducts;
    @Mock private com.mall4j.cloud.common.security.BusinessAccess dashboardAccess;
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
        verify(orderFeignClient).getMerchantDashboardOrderCounts(301L);
        verify(productFeignClient).getMerchantProductCounts(301L);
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

    private void ownedShop() {
        authenticate(1,21L,301L);var shop=new ShopDetailVO();shop.setShopId(301L);shop.setShopStatus(1);
        when(shopUserMapper.getShopIdByUserId(21L)).thenReturn(301L);when(shopDetailMapper.getByShopId(301L)).thenReturn(shop);
        when(permissionFeignClient.checkPermission(21L,1,"/m/dashboard",0,301L,1)).thenReturn(ServerResponseEntity.success(true));
    }
    @Test
    void hidesOrderRowsUnlessOrderListIsAuthorized() {
        ownedShop();
        var rows = List.of(Map.of("orderId", "101"));
        when(workbenchOrders.facts(301)).thenReturn(ServerResponseEntity.success(Map.of(
                "pendingOrders", 1L, "pendingAftersales", 0L, "recentOrders", rows, "internal", rows)));
        when(workbenchProducts.facts(301)).thenReturn(ServerResponseEntity.success(Map.of(
                "pendingProducts", 0L, "unrepliedReviews", 0L)));
        var restricted = (Map<?,?>)service.dashboard();
        assertEquals(List.of(), restricted.get("recentOrders"));
        assertEquals(false, restricted.containsKey("internal"));
        when(dashboardAccess.canRead(1, "/m/order/page")).thenReturn(true);
        assertEquals(rows, ((Map<?,?>)service.dashboard()).get("recentOrders"));
    }

    @Test
    void aggregatesAuthoritativeFactsForTheVerifiedTenant() {
        ownedShop();when(workbenchOrders.facts(301)).thenReturn(ServerResponseEntity.success(Map.of("pendingOrders",6L,"pendingAftersales",3L,"recentOrders",List.of())));
        when(workbenchProducts.facts(301)).thenReturn(ServerResponseEntity.success(Map.of("pendingProducts",2L,"unrepliedReviews",4L)));
        var actual=(Map<?,?>)service.dashboard();assertEquals(6L,actual.get("pendingOrders"));assertEquals(3L,actual.get("pendingAftersales"));assertEquals(4L,actual.get("unrepliedReviews"));
        verify(workbenchOrders).facts(301);verify(workbenchProducts).facts(301);
    }
    @Test void rejectsMissingAndInvalidUpstreamCountsRatherThanReturningZero() {
        ownedShop();when(workbenchOrders.facts(301)).thenReturn(ServerResponseEntity.success(Map.of("pendingOrders",6L,"pendingAftersales",3L,"recentOrders",List.of())));
        when(workbenchProducts.facts(301)).thenReturn(ServerResponseEntity.success(Map.of("pendingProducts",2L)));
        assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,service::dashboard).getCode());
        when(workbenchProducts.facts(301)).thenReturn(ServerResponseEntity.success(Map.of("pendingProducts",-1L,"unrepliedReviews",4L)));
        assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,service::dashboard).getCode());
    }
    @Test void mapsAnUnavailableSourceToV1DependencyFailure() {
        ownedShop();when(workbenchOrders.facts(301)).thenThrow(new IllegalStateException("upstream unavailable"));
        var failure=assertThrows(ApiV1Exception.class,service::dashboard);assertEquals("SERVICE_UNAVAILABLE",failure.getCode());assertEquals("dataSources",failure.getFieldErrors().get(0).field());
    }
}
