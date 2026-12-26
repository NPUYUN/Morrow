package com.mall4j.cloud.platform.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.product.feign.ProductDashboardFeignClient;
import com.mall4j.cloud.api.product.vo.DashboardProductCountsVO;
import com.mall4j.cloud.api.rbac.constant.HttpMethodEnum;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.platform.vo.DashboardKnownCounts;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Platform dashboard coordinator. It fails closed while required review domains are absent. */
@Service
public class DashboardService {

    @Autowired private ProductDashboardFeignClient productDashboardFeignClient;
    @Autowired private PermissionFeignClient permissionFeignClient;

    @Autowired private com.mall4j.cloud.common.security.BusinessAccess dashboardAccess;
    @Autowired private com.mall4j.cloud.api.order.feign.WorkbenchOrderFeignClient workbenchOrders;
    @Autowired private com.mall4j.cloud.api.product.feign.WorkbenchProductFeignClient workbenchProducts;
    @Autowired private com.mall4j.cloud.api.multishop.feign.WorkbenchApplicationFeignClient workbenchApplications;
    public Object dashboard() {
        dashboardAccess.require(2, "/p/dashboard", 1);
        var orders = source(() -> workbenchOrders.facts(0), "orders");
        var products = source(() -> workbenchProducts.facts(0), "products");
        var applications = source(workbenchApplications::facts, "applications");
        java.util.Map<String,Object> facts = new java.util.LinkedHashMap<>();
        facts.put("pendingOrders", count(orders, "pendingOrders"));
        facts.put("pendingAftersales", count(orders, "pendingAftersales"));
        facts.put("pendingProducts", count(products, "pendingProducts"));
        facts.put("unrepliedReviews", count(products, "unrepliedReviews"));
        facts.put("pendingApplications", count(applications, "pendingApplications"));
        facts.put("recentOrders", java.util.List.of());
        facts.put("recentApplications", dashboardAccess.canRead(2, "/mall4cloud_multishop/p/shop_applications/page")
                ? recent(applications, "recentApplications") : java.util.List.of());
        facts.put("generatedAt", java.time.Instant.now().toString());
        return facts;
    }

    private <T> T source(java.util.function.Supplier<ServerResponseEntity<T>> call, String source) {
        try {
            var response = call.get();
            if (response == null || !response.isSuccess() || response.getData() == null)
                throw ApiV1Exception.fieldError("SERVICE_UNAVAILABLE", source, "工作台数据源暂不可用");
            return response.getData();
        } catch (ApiV1Exception exception) { throw exception; }
        catch (RuntimeException exception) {
            throw ApiV1Exception.fieldError("SERVICE_UNAVAILABLE", source, "工作台数据源暂不可用");
        }
    }

    private int count(java.util.Map<String, ?> facts, String name) {
        Object value = facts.get(name);
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            long count = ((Number)value).longValue();
            if (count >= 0 && count <= Integer.MAX_VALUE) return (int) count;
        }
        throw ApiV1Exception.fieldError("SERVICE_UNAVAILABLE", name, "工作台计数未确认");
    }

    private java.util.List<?> recent(java.util.Map<String, ?> facts, String name) {
        if (facts.get(name) instanceof java.util.List<?> rows && rows.size() <= 5
                && rows.stream().allMatch(row -> row instanceof java.util.Map<?, ?>)) return rows;
        throw ApiV1Exception.fieldError("SERVICE_UNAVAILABLE", name, "工作台近期记录未确认");
    }

    /** Kept package-visible for source-level regression tests; never returned as a complete Dashboard. */
    DashboardKnownCounts collectKnownCounts() {
        UserInfoInTokenBO identity = AuthUserContext.get();
        if (identity == null || !SysTypeEnum.PLATFORM.value().equals(identity.getSysType())
                || identity.getUserId() == null) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        requirePlatformDashboardPermission(identity);
        DashboardProductCountsVO products = callProductCounts();
        return new DashboardKnownCounts(Math.toIntExact(products.getPendingProducts()));
    }

    private void requirePlatformDashboardPermission(UserInfoInTokenBO identity) {
        try {
            ServerResponseEntity<Boolean> permission = permissionFeignClient.checkPermission(
                    identity.getUserId(), SysTypeEnum.PLATFORM.value(), "/p/dashboard", identity.getIsAdmin(),
                    null, HttpMethodEnum.GET.value());
            if (permission == null || !permission.isSuccess() || !Boolean.TRUE.equals(permission.getData())) {
                throw ApiV1Exception.rejected("FORBIDDEN");
            }
        } catch (ApiV1Exception exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw ApiV1Exception.fieldError("SERVICE_UNAVAILABLE", "permission", "权限服务暂不可用");
        }
    }

    private DashboardProductCountsVO callProductCounts() {
        try {
            ServerResponseEntity<DashboardProductCountsVO> response = productDashboardFeignClient.getPlatformProductCounts();
            DashboardProductCountsVO result = response == null || !response.isSuccess() ? null : response.getData();
            if (result == null || result.getPendingProducts() == null || result.getPendingProducts() < 0
                    || result.getPendingProducts() > Integer.MAX_VALUE) {
                throw ApiV1Exception.fieldError("SERVICE_UNAVAILABLE", "product.pendingProducts", "商品库未返回有效待审核计数");
            }
            return result;
        } catch (ApiV1Exception exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw ApiV1Exception.fieldError("SERVICE_UNAVAILABLE", "product.pendingProducts", "商品统计服务暂不可用");
        }
    }
}
