package com.mall4j.cloud.api.multishop.dto;
public record CouponReservationTransferRequest(Long userId, String sourceGroupId, String targetGroupId, String requestDigest) { }
