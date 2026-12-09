package com.mall4j.cloud.api.order.vo;

import java.io.Serializable;
import java.util.List;

/** Null totals mean rights recovery has not yet been confirmed. */
public record MarketingRefundResultVO(String status,Long refundedPoints,Long reversedRewardPoints,
                                      List<String> returnedCouponIds) implements Serializable { }
