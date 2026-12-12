package com.mall4j.cloud.api.order.feign;

import com.mall4j.cloud.api.order.vo.DashboardOrderCountsVO;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/** Internal, shop-scoped dashboard read with a bounded timeout. */
@FeignClient(value = "mall4cloud-order", contextId = "orderDashboard", configuration = DashboardFeignConfiguration.class)
public interface OrderDashboardFeignClient {
    @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/dashboard/orders/merchant/{shopId}")
    ServerResponseEntity<DashboardOrderCountsVO> getMerchantDashboardOrderCounts(@PathVariable("shopId") Long shopId);
}
