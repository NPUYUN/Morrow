package com.mall4j.cloud.product.controller.platform;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.dto.ReasonInput;
import com.mall4j.cloud.product.dto.ReviewDecisionDTO;
import com.mall4j.cloud.product.service.ProductReviewService;
import com.mall4j.cloud.product.vo.ProductAdminVO;
import com.mall4j.cloud.product.vo.ProductReviewPageVO;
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

@RestController("platformProductReviewController")
@RequestMapping("/p/spu")
public class ProductReviewController {
    @Autowired private ProductReviewService productReviewService;

    @GetMapping("/reviews/page")
    public ServerResponseEntity<ProductReviewPageVO<ProductAdminVO>> reviewQueue(
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String reviewStatus,
            @RequestParam(required = false) String shopId) {
        return ServerResponseEntity.success(productReviewService.reviewQueue(pageNum, pageSize, keyword, reviewStatus, shopId));
    }

    @PostMapping("/{spuId}/review")
    public ServerResponseEntity<ProductAdminVO> review(@PathVariable String spuId,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ReviewDecisionDTO request) {
        return ServerResponseEntity.success(productReviewService.review(spuId, idempotencyKey, request));
    }

    @PostMapping("/{spuId}/offline")
    public ServerResponseEntity<ProductAdminVO> offline(@PathVariable String spuId,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ReasonInput request) {
        return ServerResponseEntity.success(productReviewService.offline(spuId, idempotencyKey, request));
    }
}
