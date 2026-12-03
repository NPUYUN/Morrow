package com.mall4j.cloud.product.service;

import com.mall4j.cloud.product.dto.consumer.ReviewAppendRequest;
import com.mall4j.cloud.product.dto.consumer.ReviewCreateRequest;
import com.mall4j.cloud.product.dto.ReviewDecisionDTO;
import com.mall4j.cloud.product.dto.consumer.ReviewReplyRequest;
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
    ProductReviewPageVO<ReviewMineVO> pageMerchant(int pageNum, int pageSize, String keyword, Boolean replied);
    ReviewMineVO getMerchant(String reviewId);
    ReviewMineVO replyMerchant(String reviewId, ReviewReplyRequest request);
    ProductReviewPageVO<ReviewMineVO> pagePlatform(int pageNum, int pageSize, String keyword, String status);
    ReviewMineVO getPlatform(String reviewId);
    ReviewMineVO audit(String reviewId, String idempotencyKey, ReviewDecisionDTO request);
    ReviewSummaryVO summary(Long spuId);
    List<OrderItemReviewEligibilityVO> eligibilityFacts(Long userId, List<String> orderItemIds);
    List<ProductOrderItemReviewStatusBO> statusFacts(Long userId, List<Long> orderItemIds);
}
