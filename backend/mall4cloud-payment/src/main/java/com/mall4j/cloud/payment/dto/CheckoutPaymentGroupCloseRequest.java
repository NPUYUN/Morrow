package com.mall4j.cloud.payment.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class CheckoutPaymentGroupCloseRequest extends StrictPaymentRequest {
    @NotNull @JsonDeserialize(using = StrictIntegerLongDeserializer.class) private Long version;
    @NotBlank @Size(max = 200) private String reason;
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
