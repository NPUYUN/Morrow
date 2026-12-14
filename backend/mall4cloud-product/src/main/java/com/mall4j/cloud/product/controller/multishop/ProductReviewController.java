package com.mall4j.cloud.product.controller.multishop;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.dto.VersionInput;
import com.mall4j.cloud.product.service.ProductReviewService;
import com.mall4j.cloud.product.vo.ProductAdminVO;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController("merchantProductReviewController")
@RequestMapping("/m/spu")
public class ProductReviewController {
    @Autowired private ProductReviewService productReviewService;

    @PostMapping("/{spuId}/submit-review")
    public ServerResponseEntity<ProductAdminVO> submitReview(@PathVariable String spuId,
                                                              @Valid @RequestBody VersionInput request) {
        return ServerResponseEntity.success(productReviewService.submitReview(spuId, request));
    }
}
