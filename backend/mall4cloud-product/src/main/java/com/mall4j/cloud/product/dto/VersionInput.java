package com.mall4j.cloud.product.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.product.util.StrictIntegerDeserializer;

public class VersionInput extends StrictProductRequest {
    @NotNull @Min(1) @Max(Integer.MAX_VALUE)
    @JsonDeserialize(using=StrictIntegerDeserializer.class) private Integer version;
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
