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
    private static final String MISSING_SOURCES = "入驻申请、售后仲裁和评价审核领域尚未接入；最近申请列表当前没有权威数据源";

    @Autowired private ProductDashboardFeignClient productDashboardFeignClient;
    @Autowired private PermissionFeignClient permissionFeignClient;

    public Object dashboard() {
        collectKnownCounts();
        throw ApiV1Exception.fieldError("SERVICE_UNAVAILABLE", "dataSources", MISSING_SOURCES);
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
