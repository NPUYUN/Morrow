package com.mall4j.cloud.payment.model;

import java.time.LocalDateTime;

/** Payment-side ordinary aftersale refund ledger; distinct from exceptional late-payment refunds. */
public class AftersaleRefund {
    private String refundId;
    private String authorizationId;
    private String businessKey;
    private String aftersaleId;
    private Long authorizationVersion;
    private String authorizationDigest;
    private String authorizationSnapshotJson;
    private String attemptId;
    private String paymentGroupId;
    private Long userId;
    private Long shopId;
    private Long orderId;
    private Long orderPayableFee;
    private Long amountFee;
    private String currency;
    private String channel;
    private String mode;
    private String status;
    private String providerRefundId;
    private String failureReason;
    private Long version;
    private Boolean pureCashOnly;
    private LocalDateTime createdAt;
    private LocalDateTime completedAt;

    public String getRefundId() { return refundId; }
    public void setRefundId(String refundId) { this.refundId = refundId; }
    public String getAuthorizationId() { return authorizationId; }
    public void setAuthorizationId(String authorizationId) { this.authorizationId = authorizationId; }
    public String getBusinessKey() { return businessKey; }
    public void setBusinessKey(String businessKey) { this.businessKey = businessKey; }
    public String getAftersaleId() { return aftersaleId; }
    public void setAftersaleId(String aftersaleId) { this.aftersaleId = aftersaleId; }
    public Long getAuthorizationVersion() { return authorizationVersion; }
    public void setAuthorizationVersion(Long authorizationVersion) { this.authorizationVersion = authorizationVersion; }
    public String getAuthorizationDigest() { return authorizationDigest; }
    public void setAuthorizationDigest(String authorizationDigest) { this.authorizationDigest = authorizationDigest; }
    public String getAuthorizationSnapshotJson() { return authorizationSnapshotJson; }
    public void setAuthorizationSnapshotJson(String authorizationSnapshotJson) { this.authorizationSnapshotJson = authorizationSnapshotJson; }
    public String getAttemptId() { return attemptId; }
    public void setAttemptId(String attemptId) { this.attemptId = attemptId; }
    public String getPaymentGroupId() { return paymentGroupId; }
    public void setPaymentGroupId(String paymentGroupId) { this.paymentGroupId = paymentGroupId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getShopId() { return shopId; }
    public void setShopId(Long shopId) { this.shopId = shopId; }
    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public Long getOrderPayableFee() { return orderPayableFee; }
    public void setOrderPayableFee(Long orderPayableFee) { this.orderPayableFee = orderPayableFee; }
    public Long getAmountFee() { return amountFee; }
    public void setAmountFee(Long amountFee) { this.amountFee = amountFee; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getProviderRefundId() { return providerRefundId; }
    public void setProviderRefundId(String providerRefundId) { this.providerRefundId = providerRefundId; }
    public String getFailureReason() { return failureReason; }
    public void setFailureReason(String failureReason) { this.failureReason = failureReason; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public Boolean getPureCashOnly() { return pureCashOnly; }
    public void setPureCashOnly(Boolean pureCashOnly) { this.pureCashOnly = pureCashOnly; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }
}
