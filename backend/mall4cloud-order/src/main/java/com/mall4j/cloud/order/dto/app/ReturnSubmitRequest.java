package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

public class ReturnSubmitRequest extends StrictCheckoutRequest {
    @JsonDeserialize(using=StrictStringValueDeserializer.class) private String carrierCode;
    @JsonDeserialize(using=StrictStringValueDeserializer.class) private String trackingNumber;
    @JsonDeserialize(using=StrictIntegerIntDeserializer.class) private Integer version;
    public String getCarrierCode(){return carrierCode;} public void setCarrierCode(String v){carrierCode=v;}
    public String getTrackingNumber(){return trackingNumber;} public void setTrackingNumber(String v){trackingNumber=v;}
    public Integer getVersion(){return version;} public void setVersion(Integer v){version=v;}
}
