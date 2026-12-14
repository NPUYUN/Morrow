package com.mall4j.cloud.api.auth.dto;

public class PaymentAuthorizationRequest {
    private Long userId;private String intentId;private Long amountFee;private String currency;
    private String password;private String proof;
    public Long getUserId(){return userId;} public void setUserId(Long v){userId=v;}
    public String getIntentId(){return intentId;} public void setIntentId(String v){intentId=v;}
    public Long getAmountFee(){return amountFee;} public void setAmountFee(Long v){amountFee=v;}
    public String getCurrency(){return currency;} public void setCurrency(String v){currency=v;}
    public String getPassword(){return password;} public void setPassword(String v){password=v;}
    public String getProof(){return proof;} public void setProof(String v){proof=v;}
    @Override public String toString(){return "PaymentAuthorizationRequest[REDACTED]";}
}
