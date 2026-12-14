package com.mall4j.cloud.api.user.dto;

/** Cumulative, authoritative order-line points returned by confirmed refunds. */
public record PointsRefundLineDTO(String orderItemId, Long cumulativeRefundedPoints) { }
