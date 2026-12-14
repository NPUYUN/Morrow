package com.mall4j.cloud.order.model;

/** Stable trade identity shared by the original and any replacement payment group. */
public class CheckoutTrade {
    private Long tradeId;
    private Long userId;
    private String activePaymentGroupId;
    private Long expiresAtEpochMs;
    private String status;
    private Long version;

    public Long getTradeId() { return tradeId; }
    public void setTradeId(Long tradeId) { this.tradeId = tradeId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getActivePaymentGroupId() { return activePaymentGroupId; }
    public void setActivePaymentGroupId(String activePaymentGroupId) { this.activePaymentGroupId = activePaymentGroupId; }
    public Long getExpiresAtEpochMs() { return expiresAtEpochMs; }
    public void setExpiresAtEpochMs(Long expiresAtEpochMs) { this.expiresAtEpochMs = expiresAtEpochMs; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}
