package com.mall4j.cloud.product.service;

/** Implemented by the order integration owner. No local fallback may assert order eligibility. */
public interface OrderReviewQualificationPort {
    Qualification findCompletedOwnedOrderItem(Long userId, Long orderItemId);

    record Qualification(Long orderItemId, Long userId, Long spuId, Long shopId, boolean completed) { }
}
