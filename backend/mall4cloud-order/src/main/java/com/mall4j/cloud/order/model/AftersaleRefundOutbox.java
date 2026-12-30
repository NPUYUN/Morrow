package com.mall4j.cloud.order.model;
public class AftersaleRefundOutbox {
    private Long outboxId; private Integer attemptCount; private String authorizationId,businessKey,status,lastErrorCode,globalXid;
    public Integer getAttemptCount(){return attemptCount;} public void setAttemptCount(Integer v){attemptCount=v;}
    public Long getOutboxId(){return outboxId;} public void setOutboxId(Long v){outboxId=v;}
    public String getAuthorizationId(){return authorizationId;} public void setAuthorizationId(String v){authorizationId=v;}
    public String getBusinessKey(){return businessKey;} public void setBusinessKey(String v){businessKey=v;}
    public String getStatus(){return status;} public void setStatus(String v){status=v;}
    public String getLastErrorCode(){return lastErrorCode;} public void setLastErrorCode(String v){lastErrorCode=v;}
    public String getGlobalXid(){return globalXid;} public void setGlobalXid(String v){globalXid=v;}
}
