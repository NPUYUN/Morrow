package com.mall4j.cloud.api.multishop.dto;
public record CouponEligibilityRequest(Long userId, Long spuId, Integer pageNum, Integer pageSize) { }
