package com.mall4j.cloud.order.dto.merchant;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.order.dto.app.StrictCheckoutRequest;
import com.mall4j.cloud.order.dto.app.StrictIntegerIntDeserializer;
import com.mall4j.cloud.order.dto.app.StrictStringValueDeserializer;

public class ReviewDecisionInput extends StrictCheckoutRequest {
    @JsonDeserialize(using=StrictIntegerIntDeserializer.class) private Integer version;
    @JsonDeserialize(using=StrictStringValueDeserializer.class) private String decision;
    @JsonDeserialize(using=StrictStringValueDeserializer.class) private String reason;
    public Integer getVersion(){return version;} public void setVersion(Integer v){version=v;}
    public String getDecision(){return decision;} public void setDecision(String v){decision=v;}
    public String getReason(){return reason;} public void setReason(String v){reason=v;}
}
