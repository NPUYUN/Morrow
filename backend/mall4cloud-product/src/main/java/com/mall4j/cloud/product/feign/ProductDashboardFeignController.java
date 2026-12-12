package com.mall4j.cloud.product.feign;

import com.mall4j.cloud.api.product.feign.ProductDashboardFeignClient;
import com.mall4j.cloud.api.product.vo.DashboardProductCountsVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.service.DashboardProductService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ProductDashboardFeignController implements ProductDashboardFeignClient {
    @Autowired private DashboardProductService dashboardProductService;

    @Override
    public ServerResponseEntity<DashboardProductCountsVO> getMerchantProductCounts(Long shopId) {
        return ServerResponseEntity.success(dashboardProductService.merchantCounts(shopId));
    }

    @Override
    public ServerResponseEntity<DashboardProductCountsVO> getPlatformProductCounts() {
        return ServerResponseEntity.success(dashboardProductService.platformCounts());
    }
}
