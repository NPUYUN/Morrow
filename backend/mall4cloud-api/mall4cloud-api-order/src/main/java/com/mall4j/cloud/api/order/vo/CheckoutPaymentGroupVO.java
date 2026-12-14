package com.mall4j.cloud.api.order.vo;

import java.io.Serializable;
import java.util.List;

/** Trusted internal snapshot of a checkout payment group. */
public class CheckoutPaymentGroupVO implements Serializable {
    private String paymentGroupId;
    private Long tradeId;
    private Long version;
    private Long userId;
    private Long payableFee;
    private Long expiresAtEpochMs;
    private String status;
    private String settlementAttemptId;
    /** Allocated amount for the child order queried by the order service; null for legacy groups. */
    private Long orderPayableFee;
    private List<Long> orderIds;

    public String getPaymentGroupId() { return paymentGroupId; }
    public void setPaymentGroupId(String paymentGroupId) { this.paymentGroupId = paymentGroupId; }
    public Long getTradeId() { return tradeId; }
    public void setTradeId(Long tradeId) { this.tradeId = tradeId; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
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
    public Long getOrderPayableFee() { return orderPayableFee; }
    public void setOrderPayableFee(Long orderPayableFee) { this.orderPayableFee = orderPayableFee; }
    public List<Long> getOrderIds() { return orderIds; }
    public void setOrderIds(List<Long> orderIds) { this.orderIds = orderIds; }
}
