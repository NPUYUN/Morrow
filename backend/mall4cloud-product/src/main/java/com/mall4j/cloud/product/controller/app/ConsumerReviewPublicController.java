package com.mall4j.cloud.product.controller.app;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.service.ConsumerReviewService;
import com.mall4j.cloud.product.vo.ProductReviewPageVO;
import com.mall4j.cloud.product.vo.consumer.ReviewPublicVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Anonymous/public review listing; the query service enforces APPROVED status in SQL. */
@RestController("consumerReviewPublicController")
@RequestMapping("/ua/spu")
public class ConsumerReviewPublicController {
    @Autowired private ConsumerReviewService reviewService;

    @GetMapping("/{spuId}/reviews")
    public ServerResponseEntity<ProductReviewPageVO<ReviewPublicVO>> page(
            @PathVariable String spuId,
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(defaultValue = "LATEST") String sort,
            @RequestParam(required = false) Boolean hasImages,
            @RequestParam(required = false) String ratingGroup) {
        return ServerResponseEntity.success(reviewService.pagePublic(spuId, pageNum, pageSize, sort, hasImages, ratingGroup));
    }
}
