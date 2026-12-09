package com.mall4j.cloud.api.multishop.dto;

import java.util.List;

/** Only the order service may construct these facts from confirmed refund authorizations. */
public record MarketingCouponRefundRequest(Long userId, String businessKey, String refundId,
                                           String paymentGroupId,
                                           List<MarketingCouponRefundCoverageDTO> coupons) { }
