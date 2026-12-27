package com.mall4j.cloud.product.controller.app;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.dto.consumer.ReviewAppendRequest;
import com.mall4j.cloud.product.dto.consumer.ReviewCreateRequest;
import com.mall4j.cloud.product.dto.consumer.ReviewDeleteRequest;
import com.mall4j.cloud.product.service.ConsumerReviewService;
import com.mall4j.cloud.product.vo.ProductReviewPageVO;
import com.mall4j.cloud.product.vo.consumer.ReviewMineVO;
import com.mall4j.cloud.product.vo.consumer.ReviewPublicVO;
import com.mall4j.cloud.product.vo.consumer.ReviewDeleteResultVO;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController("consumerReviewController")
@RequestMapping("/a/reviews")
public class ConsumerReviewController {
    @Autowired private ConsumerReviewService reviewService;

    @PostMapping
    public ServerResponseEntity<ReviewMineVO> create(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                                    @Valid @RequestBody ReviewCreateRequest request) {
        return ServerResponseEntity.success(reviewService.create(idempotencyKey, request));
    }

    @PostMapping("/content-check")
    public ServerResponseEntity<Map<String, Boolean>> checkContent(@RequestBody ContentCheckRequest request) {
        return ServerResponseEntity.success(Map.of("blocked", reviewService.checkContent(request.content())));
    }

    public record ContentCheckRequest(String content) {}

    @GetMapping("/page")
    public ServerResponseEntity<ProductReviewPageVO<ReviewMineVO>> page(
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String status) {
        return ServerResponseEntity.success(reviewService.pageMine(pageNum, pageSize, status));
    }

    @PostMapping("/{reviewId}/append")
    public ServerResponseEntity<ReviewMineVO> append(@PathVariable String reviewId,
                                                     @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                     @Valid @RequestBody ReviewAppendRequest request) {
        return ServerResponseEntity.success(reviewService.append(reviewId, idempotencyKey, request));
    }

    @DeleteMapping("/{reviewId}")
    public ServerResponseEntity<ReviewDeleteResultVO> delete(@PathVariable String reviewId,
                                                             @Valid @RequestBody ReviewDeleteRequest request) {
        return ServerResponseEntity.success(reviewService.delete(reviewId, request));
    }
}
