package com.mall4j.cloud.product.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.product.util.StrictIdStringDeserializer;
import com.mall4j.cloud.product.util.StrictIntegerDeserializer;

public class ProductUpdateDTO extends ProductWriteDTO {
    @NotBlank @Pattern(regexp="^[1-9][0-9]{0,18}$") @JsonDeserialize(using=StrictIdStringDeserializer.class) private String spuId;
    @NotNull @Min(1) @Max(Integer.MAX_VALUE) @JsonDeserialize(using=StrictIntegerDeserializer.class) private Integer version;
    private boolean brandIdPresent;
    @Override public void setBrandId(String brandId) { super.setBrandId(brandId); brandIdPresent = true; }
    public boolean isBrandIdPresent() { return brandIdPresent; }
    public String getSpuId() { return spuId; }
    public void setSpuId(String spuId) { this.spuId = spuId; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
