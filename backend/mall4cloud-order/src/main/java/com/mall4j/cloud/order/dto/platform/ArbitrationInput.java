package com.mall4j.cloud.order.dto.platform;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.order.dto.app.StrictCheckoutRequest;
import com.mall4j.cloud.order.dto.app.StrictIntegerIntDeserializer;
import com.mall4j.cloud.order.dto.app.StrictIntegerLongDeserializer;
import com.mall4j.cloud.order.dto.app.StrictStringValueDeserializer;

public class ArbitrationInput extends StrictCheckoutRequest {
    @JsonDeserialize(using=StrictStringValueDeserializer.class) private String decision;
    @JsonDeserialize(using=StrictStringValueDeserializer.class) private String reason;
    @JsonDeserialize(using=StrictIntegerLongDeserializer.class) private Long refundGoodsFee;
    @JsonDeserialize(using=StrictIntegerLongDeserializer.class) private Long refundFreightFee;
    @JsonDeserialize(using=StrictIntegerIntDeserializer.class) private Integer version;
    public String getDecision(){return decision;} public void setDecision(String v){decision=v;}
    public String getReason(){return reason;} public void setReason(String v){reason=v;}
    public Long getRefundGoodsFee(){return refundGoodsFee;} public void setRefundGoodsFee(Long v){refundGoodsFee=v;}
    public Long getRefundFreightFee(){return refundFreightFee;} public void setRefundFreightFee(Long v){refundFreightFee=v;}
    public Integer getVersion(){return version;} public void setVersion(Integer v){version=v;}
}
