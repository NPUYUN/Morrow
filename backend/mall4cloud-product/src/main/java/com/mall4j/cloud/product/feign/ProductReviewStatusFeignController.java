package com.mall4j.cloud.product.feign;

import com.mall4j.cloud.api.order.bo.ProductOrderItemReviewStatusBO;
import com.mall4j.cloud.api.order.dto.ProductReviewStatusQueryDTO;
import com.mall4j.cloud.api.order.feign.ProductReviewStatusFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.service.ConsumerReviewService;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Order-detail projection bridge. It reads product review rows only and never calls order. */
@RestController
public class ProductReviewStatusFeignController implements ProductReviewStatusFeignClient {
    private final ConsumerReviewService reviewService;
    public ProductReviewStatusFeignController(ConsumerReviewService reviewService) { this.reviewService = reviewService; }

    @Override
    public ServerResponseEntity<List<ProductOrderItemReviewStatusBO>> getOrderItemReviewStatuses(ProductReviewStatusQueryDTO query) {
        if (query == null || query.getUserId() == null || query.getUserId() <= 0
                || query.getOrderItemIds() == null || query.getOrderItemIds().isEmpty()
                || query.getOrderItemIds().size() > 100) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "orderItemIds", "内部订单明细查询参数不合法");
        }
        return ServerResponseEntity.success(reviewService.statusFacts(query.getUserId(), query.getOrderItemIds()));
    }
}
