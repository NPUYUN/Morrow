package com.mall4j.cloud.payment.model;

import java.util.Date;

public class CheckoutPaymentAttempt {
    private String attemptId;
    private String paymentGroupId;
    private Long userId;
    private String idempotencyKey;
    private String operationPath;
    private String requestDigest;
    private String channel;
    private String mode;
    private Long payId;
    private Long payableFee;
    private String currency;
    private String status;
    private String providerTradeNo;
    private String failureReason;
    private Long paidFee;
    private Long paidAtEpochMs;
    private Long expiresAtEpochMs;

    public String getAttemptId() { return attemptId; }
    public void setAttemptId(String attemptId) { this.attemptId = attemptId; }
    public String getPaymentGroupId() { return paymentGroupId; }
    public void setPaymentGroupId(String paymentGroupId) { this.paymentGroupId = paymentGroupId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getOperationPath() { return operationPath; }
    public void setOperationPath(String operationPath) { this.operationPath = operationPath; }
    public String getRequestDigest() { return requestDigest; }
    public void setRequestDigest(String requestDigest) { this.requestDigest = requestDigest; }
    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public Long getPayId() { return payId; }
    public void setPayId(Long payId) { this.payId = payId; }
    public Long getPayableFee() { return payableFee; }
    public void setPayableFee(Long payableFee) { this.payableFee = payableFee; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getProviderTradeNo() { return providerTradeNo; }
    public void setProviderTradeNo(String providerTradeNo) { this.providerTradeNo = providerTradeNo; }
    public String getFailureReason() { return failureReason; }
    public void setFailureReason(String failureReason) { this.failureReason = failureReason; }
    public Long getPaidFee() { return paidFee; }
    public void setPaidFee(Long paidFee) { this.paidFee = paidFee; }
    public Long getPaidAtEpochMs() { return paidAtEpochMs; }
    public void setPaidAtEpochMs(Long paidAtEpochMs) { this.paidAtEpochMs = paidAtEpochMs; }
    public Long getExpiresAtEpochMs() { return expiresAtEpochMs; }
    public void setExpiresAtEpochMs(Long expiresAtEpochMs) { this.expiresAtEpochMs = expiresAtEpochMs; }
}
