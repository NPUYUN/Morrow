package com.mall4j.cloud.api.multishop.dto;

public record CouponClaimRequest(Long couponId,Long userId,String idempotencyKey) { }
