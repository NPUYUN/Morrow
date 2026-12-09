package com.mall4j.cloud.api.user.dto;

/** Internal event emitted only after order ownership and approved review eligibility are verified. */
public record PointsReviewRewardRequest(Long userId,String orderItemId,String reviewId,String businessKey) { }
