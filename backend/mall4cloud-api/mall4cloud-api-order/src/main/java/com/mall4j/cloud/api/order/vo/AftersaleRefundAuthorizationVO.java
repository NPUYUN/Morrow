package com.mall4j.cloud.api.order.vo;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;

/** Immutable approved refund facts. Only returned by an authenticated order-to-payment service call. */
public record AftersaleRefundAuthorizationVO(
        String authorizationId,
        String businessKey,
        String status,
        String aftersaleId,
        Long approvalVersion,
        Long userId,
        Long shopId,
        Long orderId,
        String paymentGroupId,
        String paymentAttemptId,
        Long orderPayableFee,
        List<Line> items,
        Long refundFreightFee,
        Long amountFee,
        String currency,
        boolean financialSnapshotComplete,
        /** True only when this snapshot proves no coupon, points or reward adjustment applies. */
        boolean pureCashOnly,
        Instant authorizedAt,
        boolean marketingRefundSupported) implements Serializable {

    public AftersaleRefundAuthorizationVO(String authorizationId,String businessKey,String status,String aftersaleId,
            Long approvalVersion,Long userId,Long shopId,Long orderId,String paymentGroupId,String paymentAttemptId,
            Long orderPayableFee,List<Line> items,Long refundFreightFee,Long amountFee,String currency,
            boolean financialSnapshotComplete,boolean pureCashOnly,Instant authorizedAt) {
        this(authorizationId,businessKey,status,aftersaleId,approvalVersion,userId,shopId,orderId,paymentGroupId,
                paymentAttemptId,orderPayableFee,items,refundFreightFee,amountFee,currency,financialSnapshotComplete,
                pureCashOnly,authorizedAt,false);
    }

    public record Line(Long orderItemId, Integer quantity, Long amountFee) implements Serializable { }
}
