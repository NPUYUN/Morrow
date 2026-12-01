package com.mall4j.cloud.product.feign;

import com.mall4j.cloud.api.product.dto.ReviewEligibilityQueryDTO;
import com.mall4j.cloud.api.product.feign.ConsumerReviewFeignClient;
import com.mall4j.cloud.api.product.vo.OrderItemReviewEligibilityVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.service.ConsumerReviewService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Internal review-fact read for order projections. It never calls the order service. */
@RestController
public class ConsumerReviewFeignController implements ConsumerReviewFeignClient {
    @Autowired private ConsumerReviewService reviewService;

    @Override
    public ServerResponseEntity<List<OrderItemReviewEligibilityVO>> getOrderItemReviewEligibility(
            ReviewEligibilityQueryDTO request) {
        if (request == null || request.getUserId() == null || !request.getUserId().matches("^[1-9][0-9]{0,18}$")
                || request.getOrderItemIds() == null || request.getOrderItemIds().isEmpty()
                || request.getOrderItemIds().size() > 100) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "orderItemIds", "用户和订单明细ID不符合内部查询契约");
        }
        Long userId;
        try { userId = Long.parseLong(request.getUserId()); }
        catch (NumberFormatException exception) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "userId", "超出Leaf ID范围");
        }
        return ServerResponseEntity.success(reviewService.eligibilityFacts(userId, request.getOrderItemIds()));
    }
}
