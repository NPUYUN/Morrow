package com.mall4j.cloud.api.user.dto;

import java.time.Instant;

/** Trusted purchase grants only; review rewards must use PointsReviewRewardRequest's unique order item. */
public record PointsGrantRequest(Long userId, String grantType, String businessKey, Long points,
                                 String remark, Instant expiresAt) { }
