package com.mall4j.cloud.api.multishop.dto;

import java.util.List;
import java.util.Map;

public record MarketingCouponQuoteRequest(Long userId,String couponId,String platformCouponId,Map<String,String> shopCouponIds,
                                          List<MarketingCouponLine> lines) { }
