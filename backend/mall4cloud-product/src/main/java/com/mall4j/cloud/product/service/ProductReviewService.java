package com.mall4j.cloud.product.service;

import com.mall4j.cloud.product.dto.ProductStatusInput;
import com.mall4j.cloud.product.dto.ReasonInput;
import com.mall4j.cloud.product.dto.ReviewDecisionDTO;
import com.mall4j.cloud.product.dto.VersionInput;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.product.vo.ProductAdminVO;
import com.mall4j.cloud.product.vo.ProductReviewPageVO;

public interface ProductReviewService {
    void assertMerchantProductRead();
    void assertPlatformProductRead();
    void assertAdminProductRead();
    ProductReviewPageVO<ProductAdminVO> projectPage(PageVO<SpuVO> page, int pageNum, int pageSize);
    ProductAdminVO getProductAdmin(Long spuId);
    ProductAdminVO submitReview(String spuId, VersionInput request);
    ProductReviewPageVO<ProductAdminVO> reviewQueue(int pageNum, int pageSize, String keyword, String reviewStatus, String shopId);
    ProductAdminVO review(String spuId, String idempotencyKey, ReviewDecisionDTO request);
    ProductAdminVO offline(String spuId, String idempotencyKey, ReasonInput request);
    ProductAdminVO changeSaleStatus(ProductStatusInput request);
}
