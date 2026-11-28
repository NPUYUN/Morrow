package com.mall4j.cloud.api.order.vo;

import java.io.Serializable;
import java.util.List;

/** Trusted internal snapshot of a checkout payment group. */
public class CheckoutPaymentGroupVO implements Serializable {
    private String paymentGroupId;
    private Long userId;
    private Long payableFee;
    private Long expiresAtEpochMs;
    private String status;
    private String settlementAttemptId;
    private List<Long> orderIds;

    public String getPaymentGroupId() { return paymentGroupId; }
    public void setPaymentGroupId(String paymentGroupId) { this.paymentGroupId = paymentGroupId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getPayableFee() { return payableFee; }
    public void setPayableFee(Long payableFee) { this.payableFee = payableFee; }
    public Long getExpiresAtEpochMs() { return expiresAtEpochMs; }
    public void setExpiresAtEpochMs(Long expiresAtEpochMs) { this.expiresAtEpochMs = expiresAtEpochMs; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSettlementAttemptId() { return settlementAttemptId; }
    public void setSettlementAttemptId(String settlementAttemptId) { this.settlementAttemptId = settlementAttemptId; }
    public List<Long> getOrderIds() { return orderIds; }
    public void setOrderIds(List<Long> orderIds) { this.orderIds = orderIds; }
}
