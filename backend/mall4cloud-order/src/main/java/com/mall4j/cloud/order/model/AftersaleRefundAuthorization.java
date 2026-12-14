package com.mall4j.cloud.order.model;

import java.util.Date;

/** Immutable, order-authored facts needed by payment to validate an aftersale refund. */
public class AftersaleRefundAuthorization {
    private String authorizationId,businessKey,paymentGroupId,paymentAttemptId,currency,itemsJson,sourceSnapshotJson;
    private Long aftersaleId,orderId,userId,shopId,orderPayableFee,refundGoodsFee,refundFreightFee,amountFee;
    private Integer approvalVersion;
    private Date authorizedAt;
    public String getAuthorizationId(){return authorizationId;} public void setAuthorizationId(String v){authorizationId=v;}
    public String getBusinessKey(){return businessKey;} public void setBusinessKey(String v){businessKey=v;}
    public String getPaymentGroupId(){return paymentGroupId;} public void setPaymentGroupId(String v){paymentGroupId=v;}
    public String getPaymentAttemptId(){return paymentAttemptId;} public void setPaymentAttemptId(String v){paymentAttemptId=v;}
    public String getCurrency(){return currency;} public void setCurrency(String v){currency=v;}
    public String getItemsJson(){return itemsJson;} public void setItemsJson(String v){itemsJson=v;}
    public String getSourceSnapshotJson(){return sourceSnapshotJson;} public void setSourceSnapshotJson(String v){sourceSnapshotJson=v;}
    public Long getAftersaleId(){return aftersaleId;} public void setAftersaleId(Long v){aftersaleId=v;}
    public Long getOrderId(){return orderId;} public void setOrderId(Long v){orderId=v;}
    public Long getUserId(){return userId;} public void setUserId(Long v){userId=v;}
    public Long getShopId(){return shopId;} public void setShopId(Long v){shopId=v;}
    public Long getOrderPayableFee(){return orderPayableFee;} public void setOrderPayableFee(Long v){orderPayableFee=v;}
    public Long getRefundGoodsFee(){return refundGoodsFee;} public void setRefundGoodsFee(Long v){refundGoodsFee=v;}
    public Long getRefundFreightFee(){return refundFreightFee;} public void setRefundFreightFee(Long v){refundFreightFee=v;}
    public Long getAmountFee(){return amountFee;} public void setAmountFee(Long v){amountFee=v;}
    public Integer getApprovalVersion(){return approvalVersion;} public void setApprovalVersion(Integer v){approvalVersion=v;}
    public Date getAuthorizedAt(){return authorizedAt;} public void setAuthorizedAt(Date v){authorizedAt=v;}
}
