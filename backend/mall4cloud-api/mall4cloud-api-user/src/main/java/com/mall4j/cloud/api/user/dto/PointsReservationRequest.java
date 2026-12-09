package com.mall4j.cloud.api.user.dto;

public record PointsReservationRequest(Long userId, String businessKey, String paymentGroupId,
                                       Long points, Long postCouponGoodsFee, String requestDigest,
                                       java.util.List<PointsReservationLineDTO> lines) { }
