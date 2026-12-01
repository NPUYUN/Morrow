package com.mall4j.cloud.product.service;

import com.mall4j.cloud.product.dto.consumer.ReviewAppendRequest;
import com.mall4j.cloud.product.dto.consumer.ReviewCreateRequest;
import com.mall4j.cloud.product.vo.ProductReviewPageVO;
import com.mall4j.cloud.product.vo.consumer.ReviewMineVO;
import com.mall4j.cloud.product.vo.consumer.ReviewPublicVO;
import com.mall4j.cloud.product.vo.consumer.ReviewSummaryVO;
import com.mall4j.cloud.api.product.vo.OrderItemReviewEligibilityVO;
import com.mall4j.cloud.api.order.bo.ProductOrderItemReviewStatusBO;

import java.util.List;

public interface ConsumerReviewService {
    ReviewMineVO create(String idempotencyKey, ReviewCreateRequest request);
    ReviewMineVO append(String reviewId, String idempotencyKey, ReviewAppendRequest request);
    ProductReviewPageVO<ReviewMineVO> pageMine(int pageNum, int pageSize, String status);
    ProductReviewPageVO<ReviewPublicVO> pagePublic(String spuId, int pageNum, int pageSize,
                                                    String sort, Boolean hasImages);
    ReviewSummaryVO summary(Long spuId);
    List<OrderItemReviewEligibilityVO> eligibilityFacts(Long userId, List<String> orderItemIds);
    List<ProductOrderItemReviewStatusBO> statusFacts(Long userId, List<Long> orderItemIds);
}
