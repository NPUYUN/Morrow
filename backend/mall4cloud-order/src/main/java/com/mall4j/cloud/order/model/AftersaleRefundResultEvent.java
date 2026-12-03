package com.mall4j.cloud.order.model;
import java.util.Date;
public class AftersaleRefundResultEvent {
    private String eventId,authorizationId,refundId,status,currency; private Long amountFee,eventVersion; private Date occurredAt;
    public String getEventId(){return eventId;} public void setEventId(String v){eventId=v;}
    public String getAuthorizationId(){return authorizationId;} public void setAuthorizationId(String v){authorizationId=v;}
    public String getRefundId(){return refundId;} public void setRefundId(String v){refundId=v;}
    public String getStatus(){return status;} public void setStatus(String v){status=v;}
    public Long getEventVersion(){return eventVersion;} public void setEventVersion(Long v){eventVersion=v;}
    public String getCurrency(){return currency;} public void setCurrency(String v){currency=v;}
    public Long getAmountFee(){return amountFee;} public void setAmountFee(Long v){amountFee=v;}
    public Date getOccurredAt(){return occurredAt;} public void setOccurredAt(Date v){occurredAt=v;}
}
