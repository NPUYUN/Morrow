package com.mall4j.cloud.api.user.dto;

public record PointsSettlementRequest(Long userId, String paymentGroupId, String eventKey) { }
