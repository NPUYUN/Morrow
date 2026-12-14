package com.mall4j.cloud.api.user.dto;

/** Points deduction allocated to one persisted order item before the payment group is opened. */
public record PointsReservationLineDTO(String orderItemId, Long points) { }
