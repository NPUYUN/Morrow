package com.mall4j.cloud.product.controller.multishop;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.dto.consumer.ReviewReplyRequest;
import com.mall4j.cloud.product.service.ConsumerReviewService;
import com.mall4j.cloud.product.vo.ProductReviewPageVO;
import com.mall4j.cloud.product.vo.consumer.ReviewMineVO;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Merchant moderation view of approved buyer reviews for the active shop only. */
@RestController("merchantConsumerReviewManagementController")
@RequestMapping("/m/reviews")
public class ConsumerReviewManagementController {
    @Autowired private ConsumerReviewService reviewService;

    @GetMapping("/page")
    public ServerResponseEntity<ProductReviewPageVO<ReviewMineVO>> page(
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean replied) {
        return ServerResponseEntity.success(reviewService.pageMerchant(pageNum, pageSize, keyword, replied));
    }

    @GetMapping("/{reviewId}")
    public ServerResponseEntity<ReviewMineVO> detail(@PathVariable String reviewId) {
        return ServerResponseEntity.success(reviewService.getMerchant(reviewId));
    }

    @PostMapping("/{reviewId}/reply")
    public ServerResponseEntity<ReviewMineVO> reply(@PathVariable String reviewId,
                                                    @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                                    @Valid @RequestBody ReviewReplyRequest request) {
        return ServerResponseEntity.success(reviewService.replyMerchant(reviewId, idempotencyKey, request));
    }
}
