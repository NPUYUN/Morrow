package com.mall4j.cloud.api.user.dto;
public record PointsReservationTransferRequest(Long userId, String sourceGroupId, String targetGroupId, String requestDigest) { }
