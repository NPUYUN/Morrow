package com.mall4j.cloud.api.product.feign;

import com.mall4j.cloud.api.product.dto.ReviewEligibilityQueryDTO;
import com.mall4j.cloud.api.product.vo.OrderItemReviewEligibilityVO;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

/** Internal read contract for order detail projections; it never queries order service. */
@FeignClient(value = "mall4cloud-product", contextId = "consumerReview")
public interface ConsumerReviewFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/reviews/order-items/eligibility")
    ServerResponseEntity<List<OrderItemReviewEligibilityVO>> getOrderItemReviewEligibility(
            @RequestBody ReviewEligibilityQueryDTO request);
}
