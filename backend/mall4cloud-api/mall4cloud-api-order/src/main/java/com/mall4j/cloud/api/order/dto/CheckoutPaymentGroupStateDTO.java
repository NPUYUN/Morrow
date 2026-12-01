package com.mall4j.cloud.api.order.dto;

import java.io.Serializable;

public class CheckoutPaymentGroupStateDTO implements Serializable {
    private String paymentGroupId;
    private String expectedStatus;
    private String nextStatus;
    private Long userId;
    private String paymentAttemptId;

    public String getPaymentGroupId() { return paymentGroupId; }
    public void setPaymentGroupId(String paymentGroupId) { this.paymentGroupId = paymentGroupId; }
    public String getExpectedStatus() { return expectedStatus; }
    public void setExpectedStatus(String expectedStatus) { this.expectedStatus = expectedStatus; }
    public String getNextStatus() { return nextStatus; }
    public void setNextStatus(String nextStatus) { this.nextStatus = nextStatus; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getPaymentAttemptId() { return paymentAttemptId; }
    public void setPaymentAttemptId(String paymentAttemptId) { this.paymentAttemptId = paymentAttemptId; }
}
