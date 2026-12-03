package com.mall4j.cloud.payment.model;

public class CheckoutPaymentFence {
    private String paymentGroupId;
    private Long userId;
    private String fenceState;
    private Long version;

    public String getPaymentGroupId() { return paymentGroupId; }
    public void setPaymentGroupId(String paymentGroupId) { this.paymentGroupId = paymentGroupId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getFenceState() { return fenceState; }
    public void setFenceState(String fenceState) { this.fenceState = fenceState; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}
