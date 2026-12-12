package com.mall4j.cloud.api.order.feign;

import com.mall4j.cloud.api.order.dto.AftersaleRefundAuthorizationQueryDTO;
import com.mall4j.cloud.api.order.dto.RefundResultEventDTO;
import com.mall4j.cloud.api.order.vo.AftersaleRefundAuthorizationVO;
import com.mall4j.cloud.api.order.vo.AftersaleRestockAuthorizationVO;
import com.mall4j.cloud.api.order.vo.MarketingRefundResultVO;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;

/** Protected order-side authorization and idempotent refund-result receiver bridge. */
@FeignClient(value = "mall4cloud-order", contextId = "orderRefund")
public interface OrderRefundFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/aftersales/refund-authorization")
    ServerResponseEntity<AftersaleRefundAuthorizationVO> getRefundAuthorization(
            @RequestBody AftersaleRefundAuthorizationQueryDTO query);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/aftersales/refund-result")
    ServerResponseEntity<Boolean> receiveRefundResult(@RequestBody RefundResultEventDTO event);

    @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/aftersales/restock-authorization")
    ServerResponseEntity<AftersaleRestockAuthorizationVO> getRestockAuthorization(@RequestParam("businessId") String businessId);

    @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/aftersales/marketing-refund-result")
    ServerResponseEntity<MarketingRefundResultVO> getMarketingRefundResult(@RequestParam("refundId") String refundId,@RequestParam("userId") Long userId);
}
