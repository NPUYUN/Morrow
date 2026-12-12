package com.mall4j.cloud.api.order.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.Serializable;
import java.time.Instant;
import java.util.List;

/** v1 Refund projection; internal TEST mode is deliberately not part of this model. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record AftersaleRefundVO(String refundId, String aftersaleId, String orderId, Long amountFee,
                               String currency, String channel, String status,
                               Long refundedPoints, Long reversedRewardPoints,
                               List<String> returnedCouponIds, Instant createdAt,
                               Instant completedAt, String failureReason, Long version,
                               String marketingCompensationStatus)
        implements Serializable {
    public AftersaleRefundVO(String refundId,String aftersaleId,String orderId,Long amountFee,String currency,
            String channel,String status,Long refundedPoints,Long reversedRewardPoints,List<String> returnedCouponIds,
            Instant createdAt,Instant completedAt,String failureReason,Long version) {
        this(refundId,aftersaleId,orderId,amountFee,currency,channel,status,refundedPoints,reversedRewardPoints,
                returnedCouponIds,createdAt,completedAt,failureReason,version,"NOT_REQUIRED");
    }
}
