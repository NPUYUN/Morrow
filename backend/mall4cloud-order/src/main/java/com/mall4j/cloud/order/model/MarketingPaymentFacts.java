package com.mall4j.cloud.order.model;

public class MarketingPaymentFacts {
    private String paymentGroupId;
    private Long userId;
    private String settlementAttemptId;
    public String getPaymentGroupId(){return paymentGroupId;}
    public void setPaymentGroupId(String v){paymentGroupId=v;}
    public Long getUserId(){return userId;}
    public void setUserId(Long v){userId=v;}
    public String getSettlementAttemptId(){return settlementAttemptId;}
    public void setSettlementAttemptId(String v){settlementAttemptId=v;}
}
