package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;

public class CancelOrderRequest extends StrictCheckoutRequest {
    @NotNull
    @JsonDeserialize(using = StrictIntegerIntDeserializer.class)
    private Integer version;
    private String reason;
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
