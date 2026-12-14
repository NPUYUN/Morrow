package com.mall4j.cloud.payment.model;

public class CheckoutRefundIntent {
    private String refundId;
    private String attemptId;
    private String paymentGroupId;
    private Long userId;
    private String businessKey;
    private Long amountFee;
    private String currency;
    private String status;
    private String providerRefundId;
    private String failureReason;

    public String getRefundId() { return refundId; }
    public void setRefundId(String refundId) { this.refundId = refundId; }
    public String getAttemptId() { return attemptId; }
    public void setAttemptId(String attemptId) { this.attemptId = attemptId; }
    public String getPaymentGroupId() { return paymentGroupId; }
    public void setPaymentGroupId(String paymentGroupId) { this.paymentGroupId = paymentGroupId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getBusinessKey() { return businessKey; }
    public void setBusinessKey(String businessKey) { this.businessKey = businessKey; }
    public Long getAmountFee() { return amountFee; }
    public void setAmountFee(Long amountFee) { this.amountFee = amountFee; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getProviderRefundId() { return providerRefundId; }
    public void setProviderRefundId(String providerRefundId) { this.providerRefundId = providerRefundId; }
    public String getFailureReason() { return failureReason; }
    public void setFailureReason(String failureReason) { this.failureReason = failureReason; }
}
