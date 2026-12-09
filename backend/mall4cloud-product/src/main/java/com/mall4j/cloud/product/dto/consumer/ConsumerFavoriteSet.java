package com.mall4j.cloud.product.dto.consumer;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.product.dto.StrictProductRequest;
import com.mall4j.cloud.product.util.StrictBooleanDeserializer;
import com.mall4j.cloud.product.util.StrictIdStringDeserializer;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public class ConsumerFavoriteSet extends StrictProductRequest {
    @NotNull
    @Pattern(regexp = "^[1-9][0-9]{0,18}$")
    @JsonDeserialize(using = StrictIdStringDeserializer.class)
    private String spuId;

    @NotNull
    @JsonDeserialize(using = StrictBooleanDeserializer.class)
    private Boolean selected;

    public String getSpuId() { return spuId; }
    public void setSpuId(String spuId) { this.spuId = spuId; }
    public Boolean getSelected() { return selected; }
    public void setSelected(Boolean selected) { this.selected = selected; }
}
