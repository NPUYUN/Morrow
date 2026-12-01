package com.mall4j.cloud.api.order.feign;

import com.mall4j.cloud.api.order.bo.ProductOrderItemReviewStatusBO;
import com.mall4j.cloud.api.order.dto.ProductReviewStatusQueryDTO;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import java.util.List;

/** Internal read of product-owned review state. Product must not call order from this endpoint. */
@FeignClient(value = "mall4cloud-product", contextId = "productReviewStatus")
public interface ProductReviewStatusFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/reviews/order-items/statuses")
    ServerResponseEntity<List<ProductOrderItemReviewStatusBO>> getOrderItemReviewStatuses(
            @RequestBody ProductReviewStatusQueryDTO query);
}
