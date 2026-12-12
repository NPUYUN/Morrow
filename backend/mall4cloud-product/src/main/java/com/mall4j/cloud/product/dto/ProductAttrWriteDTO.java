package com.mall4j.cloud.product.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.product.util.StrictIdStringDeserializer;
import com.mall4j.cloud.product.util.StrictStringDeserializer;
import com.mall4j.cloud.product.util.StrictBooleanDeserializer;

public class ProductAttrWriteDTO extends StrictProductRequest {
    @NotBlank @Pattern(regexp = "^[1-9][0-9]{0,18}$") @Size(max=19)
    @JsonDeserialize(using=StrictIdStringDeserializer.class) private String attrId;
    @NotBlank @Size(max=100) @JsonDeserialize(using=StrictStringDeserializer.class) private String name;
    @NotBlank @Size(max=255) @JsonDeserialize(using=StrictStringDeserializer.class) private String value;
    @NotNull @JsonDeserialize(using=StrictBooleanDeserializer.class) private Boolean saleAttribute;
    public String getAttrId() { return attrId; }
    public void setAttrId(String attrId) { this.attrId = attrId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }
    public Boolean getSaleAttribute() { return saleAttribute; }
    public void setSaleAttribute(Boolean saleAttribute) { this.saleAttribute = saleAttribute; }
}
