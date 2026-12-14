package com.mall4j.cloud.api.order.feign;

import com.mall4j.cloud.api.order.vo.PaymentGroupFreezeVO;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(value = "mall4cloud-payment", contextId = "checkoutPayment")
public interface CheckoutPaymentFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/checkout/payment-groups/{paymentGroupId}/fence-orphan")
    ServerResponseEntity<PaymentGroupFreezeVO> fenceOrphan(@PathVariable("paymentGroupId") String paymentGroupId,@RequestParam("userId") Long userId);

    @org.springframework.web.bind.annotation.GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/checkout/payment-groups/{paymentGroupId}/unresolved-refunds")
    ServerResponseEntity<Boolean> hasUnresolvedRefunds(@PathVariable("paymentGroupId") String paymentGroupId,
                                                      @RequestParam("userId") Long userId);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/checkout/payment-groups/{paymentGroupId}/freeze")
    ServerResponseEntity<PaymentGroupFreezeVO> freezeGroup(@PathVariable("paymentGroupId") String paymentGroupId,
                                                           @RequestParam("userId") Long userId);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/checkout/payment-groups/{paymentGroupId}/resume")
    ServerResponseEntity<PaymentGroupFreezeVO> resumeGroup(@PathVariable("paymentGroupId") String paymentGroupId,
                                                           @RequestParam("userId") Long userId);
}
