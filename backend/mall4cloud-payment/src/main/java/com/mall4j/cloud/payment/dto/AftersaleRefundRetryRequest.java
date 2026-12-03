package com.mall4j.cloud.payment.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;

public class AftersaleRefundRetryRequest extends StrictPaymentRequest {
    @NotNull @Min(1) @Max(2147483647L) @JsonDeserialize(using = StrictIntegerLongDeserializer.class)
    private Long version;

    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}
