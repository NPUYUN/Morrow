package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

@JsonIgnoreProperties(ignoreUnknown = false)
public class ReasonInput extends StrictCheckoutRequest {
    @JsonDeserialize(using = StrictIntegerIntDeserializer.class)
    private Integer version;
    @JsonDeserialize(using = StrictStringValueDeserializer.class)
    private String reason;
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
