package com.mall4j.cloud.api.product.feign;

import com.mall4j.cloud.api.product.vo.DashboardProductCountsVO;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/** Internal, server-authenticated dashboard reads; never expose these paths through the gateway. */
@FeignClient(value = "mall4cloud-product", contextId = "productDashboard", configuration = ProductDashboardFeignConfiguration.class)
public interface ProductDashboardFeignClient {

    @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/dashboard/products/merchant/{shopId}")
    ServerResponseEntity<DashboardProductCountsVO> getMerchantProductCounts(@PathVariable("shopId") Long shopId);

    @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/dashboard/products/platform")
    ServerResponseEntity<DashboardProductCountsVO> getPlatformProductCounts();
}
