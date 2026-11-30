package com.mall4j.cloud.product.dto;
import jakarta.validation.constraints.NotBlank;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.product.util.StrictIdStringDeserializer;
import com.mall4j.cloud.product.util.StrictIntegerDeserializer;
import com.mall4j.cloud.product.util.StrictStringDeserializer;

public class ProductStatusInput extends StrictProductRequest {
    @NotBlank
    @JsonDeserialize(using=StrictIdStringDeserializer.class) @Pattern(regexp="^[1-9][0-9]{0,18}$") @Size(max=19) private String spuId;
    @NotNull @Min(1) @Max(Integer.MAX_VALUE)
    @JsonDeserialize(using=StrictIntegerDeserializer.class) private Integer version;
    @NotNull @Min(0) @Max(1)
    @JsonDeserialize(using=StrictIntegerDeserializer.class) private Integer status;
    @NotNull @Size(max = 500)
    @JsonDeserialize(using=StrictStringDeserializer.class)
    private String reason;
    public String getSpuId() { return spuId; }
    public void setSpuId(String spuId) { this.spuId = spuId; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
