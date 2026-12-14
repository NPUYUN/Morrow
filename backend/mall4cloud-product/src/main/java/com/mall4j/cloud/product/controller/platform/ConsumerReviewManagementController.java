package com.mall4j.cloud.product.controller.platform;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.dto.ReviewDecisionDTO;
import com.mall4j.cloud.product.service.ConsumerReviewService;
import com.mall4j.cloud.product.vo.ProductReviewPageVO;
import com.mall4j.cloud.product.vo.consumer.ReviewMineVO;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Platform queue for buyer reviews; distinct from SPU sale-approval routes. */
@RestController("platformConsumerReviewManagementController")
@RequestMapping("/p/reviews")
public class ConsumerReviewManagementController {
    @Autowired private ConsumerReviewService reviewService;

    @GetMapping("/page")
    public ServerResponseEntity<ProductReviewPageVO<ReviewMineVO>> page(
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status) {
        return ServerResponseEntity.success(reviewService.pagePlatform(pageNum, pageSize, keyword, status));
    }

    @GetMapping("/{reviewId}")
    public ServerResponseEntity<ReviewMineVO> detail(@PathVariable String reviewId) {
        return ServerResponseEntity.success(reviewService.getPlatform(reviewId));
    }

    @PostMapping("/{reviewId}/review")
    public ServerResponseEntity<ReviewMineVO> review(@PathVariable String reviewId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody ReviewDecisionDTO request) {
        return ServerResponseEntity.success(reviewService.audit(reviewId, idempotencyKey, request));
    }
}
