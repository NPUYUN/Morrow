package com.mall4j.cloud.api.order.feign;

import com.mall4j.cloud.api.order.dto.AftersaleRefundCreateDTO;
import com.mall4j.cloud.api.order.vo.AftersaleRefundVO;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/** Protected order-to-payment API for creating or recovering the same aftersale refund intention. */
@FeignClient(value = "mall4cloud-payment", contextId = "aftersaleRefund")
public interface AftersaleRefundFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/aftersale-refunds")
    ServerResponseEntity<AftersaleRefundVO> createOrRecover(@RequestBody AftersaleRefundCreateDTO request);

    @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/aftersale-refunds/by-business-key")
    ServerResponseEntity<AftersaleRefundVO> getByBusinessKey(@RequestParam("businessKey") String businessKey);

    @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/aftersale-refunds/{refundId}")
    ServerResponseEntity<AftersaleRefundVO> getByRefundId(@PathVariable("refundId") String refundId);
}
