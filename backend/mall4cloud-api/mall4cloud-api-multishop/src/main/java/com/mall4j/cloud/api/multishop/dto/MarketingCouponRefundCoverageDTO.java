package com.mall4j.cloud.api.multishop.dto;

/** Cumulative, server-owned refund facts for every order item covered by one coupon. */
public record MarketingCouponRefundCoverageDTO(String couponInstanceId, Long originalCoveredGoodsFee,
                                              Long cumulativeRefundedCoveredGoodsFee,
                                              Boolean allCoveredItemsRefunded) { }
