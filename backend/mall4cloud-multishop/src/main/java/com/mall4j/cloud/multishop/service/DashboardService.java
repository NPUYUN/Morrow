package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.order.feign.OrderDashboardFeignClient;
import com.mall4j.cloud.api.order.vo.DashboardOrderCountsVO;
import com.mall4j.cloud.api.rbac.constant.HttpMethodEnum;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.api.product.feign.ProductDashboardFeignClient;
import com.mall4j.cloud.api.product.vo.DashboardProductCountsVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.multishop.mapper.ShopDetailMapper;
import com.mall4j.cloud.multishop.mapper.ShopUserMapper;
import com.mall4j.cloud.multishop.vo.DashboardKnownCounts;
import com.mall4j.cloud.api.multishop.vo.ShopDetailVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Merchant dashboard coordinator. Missing business domains are surfaced as v1 dependency errors. */
@Service
public class DashboardService {

    @Autowired private ShopUserMapper shopUserMapper;
    @Autowired private ShopDetailMapper shopDetailMapper;
    @Autowired private OrderDashboardFeignClient orderFeignClient;
    @Autowired private ProductDashboardFeignClient productDashboardFeignClient;
    @Autowired private PermissionFeignClient permissionFeignClient;

    @Autowired private com.mall4j.cloud.common.security.BusinessAccess dashboardAccess;
    @Autowired private com.mall4j.cloud.api.order.feign.WorkbenchOrderFeignClient workbenchOrders;
    @Autowired private com.mall4j.cloud.api.product.feign.WorkbenchProductFeignClient workbenchProducts;
    public Object dashboard() {
        var identity=dashboardAccess.require(1,"/m/dashboard",1);long shop=identity.getTenantId();
        var orders=workbenchOrders.facts(shop);var products=workbenchProducts.facts(shop);
        if(orders==null || !orders.isSuccess() || orders.getData()==null || products==null || !products.isSuccess() || products.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        java.util.Map<String,Object> facts=new java.util.LinkedHashMap<>();facts.putAll(orders.getData());facts.putAll(products.getData());facts.put("pendingApplications",0L);facts.put("recentApplications",java.util.List.of());facts.put("generatedAt",java.time.Instant.now().toString());return facts;
    }

    /** Kept package-visible for source-level regression tests; never returned as a complete Dashboard. */
    DashboardKnownCounts collectKnownCounts() {
        Long shopId = authenticatedShopId();
        DashboardOrderCountsVO orders = callOrderCounts(shopId);
        DashboardProductCountsVO products = callProductCounts(shopId);
        return new DashboardKnownCounts(Math.toIntExact(orders.getPendingOrders()), Math.toIntExact(products.getPendingProducts()));
    }

    private Long authenticatedShopId() {
        UserInfoInTokenBO identity = AuthUserContext.get();
        if (identity == null || !SysTypeEnum.MULTISHOP.value().equals(identity.getSysType())
                || identity.getUserId() == null || identity.getTenantId() == null || identity.getTenantId() <= 0) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        Long ownedShopId;
        ShopDetailVO shop;
        try {
            ownedShopId = shopUserMapper.getShopIdByUserId(identity.getUserId());
            shop = ownedShopId == null ? null : shopDetailMapper.getByShopId(ownedShopId);
        } catch (RuntimeException exception) {
            throw ApiV1Exception.fieldError("SERVICE_UNAVAILABLE", "identity.shop", "商家店铺归属暂不可确认");
        }
        if (!identity.getTenantId().equals(ownedShopId) || shop == null
                || !identity.getTenantId().equals(shop.getShopId())
                || Integer.valueOf(-1).equals(shop.getShopStatus())) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        try {
            ServerResponseEntity<Boolean> permission = permissionFeignClient.checkPermission(
                    identity.getUserId(), SysTypeEnum.MULTISHOP.value(), "/m/dashboard", identity.getIsAdmin(),
                    identity.getTenantId(), HttpMethodEnum.GET.value());
            if (permission == null || !permission.isSuccess() || !Boolean.TRUE.equals(permission.getData())) {
                throw ApiV1Exception.rejected("FORBIDDEN");
            }
        } catch (ApiV1Exception exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw ApiV1Exception.fieldError("SERVICE_UNAVAILABLE", "permission", "权限服务暂不可用");
        }
        return identity.getTenantId();
    }

    private DashboardOrderCountsVO callOrderCounts(Long shopId) {
        try {
            ServerResponseEntity<DashboardOrderCountsVO> response = orderFeignClient.getMerchantDashboardOrderCounts(shopId);
            DashboardOrderCountsVO result = response == null || !response.isSuccess() ? null : response.getData();
            if (result == null || !validCount(result.getPendingOrders())) {
                throw unavailable("order.pendingOrders", "订单库未返回有效待发货计数");
            }
            return result;
        } catch (ApiV1Exception exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw unavailable("order.pendingOrders", "订单统计服务暂不可用");
        }
    }

    private DashboardProductCountsVO callProductCounts(Long shopId) {
        try {
            ServerResponseEntity<DashboardProductCountsVO> response = productDashboardFeignClient.getMerchantProductCounts(shopId);
            DashboardProductCountsVO result = response == null || !response.isSuccess() ? null : response.getData();
            if (result == null || !validCount(result.getPendingProducts())) {
                throw unavailable("product.pendingProducts", "商品库未返回有效待上架计数");
            }
            return result;
        } catch (ApiV1Exception exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw unavailable("product.pendingProducts", "商品统计服务暂不可用");
        }
    }

    private boolean validCount(Long count) { return count != null && count >= 0 && count <= Integer.MAX_VALUE; }

    private ApiV1Exception unavailable(String field, String reason) {
        return ApiV1Exception.fieldError("SERVICE_UNAVAILABLE", field, reason);
    }
}
