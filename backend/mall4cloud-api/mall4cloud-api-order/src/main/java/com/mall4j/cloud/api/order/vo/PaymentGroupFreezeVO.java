package com.mall4j.cloud.api.order.vo;

import java.io.Serializable;

public class PaymentGroupFreezeVO implements Serializable {
    private String paymentGroupId;
    private String result;

    public String getPaymentGroupId() { return paymentGroupId; }
    public void setPaymentGroupId(String paymentGroupId) { this.paymentGroupId = paymentGroupId; }
    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
}
