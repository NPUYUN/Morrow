package com.mall4j.cloud.product.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.product.util.StrictIntegerDeserializer;
import com.mall4j.cloud.product.util.StrictStringDeserializer;

public class ReviewDecisionDTO extends StrictProductRequest {
    @NotNull @Min(1) @Max(Integer.MAX_VALUE)
    @JsonDeserialize(using=StrictIntegerDeserializer.class) private Integer version;
    @NotBlank @JsonDeserialize(using=StrictStringDeserializer.class)
    private String decision;
    @NotNull @Size(max = 500) @JsonDeserialize(using=StrictStringDeserializer.class)
    private String reason;
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public String getDecision() { return decision; }
    public void setDecision(String decision) { this.decision = decision; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
