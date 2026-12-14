package com.mall4j.cloud.api.user.dto;

import java.util.List;

/** Only the order service may derive these facts from its persisted refund allocations. */
public record PointsRefundRequest(Long userId, String businessKey, String refundId, String paymentGroupId,
                                 List<PointsRefundLineDTO> lines, Long originalGroupPaidGoodsFee,
                                 Long cumulativeRefundedGroupGoodsFee) { }
