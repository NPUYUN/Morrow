package com.mall4j.cloud.product.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.product.util.StrictIntegerDeserializer;

public class InventoryAdjustmentDTO {
    private String skuId;
    @JsonDeserialize(using = StrictIntegerDeserializer.class)
    private Integer delta;
    private String kind;
    private String reason;
    @JsonDeserialize(using = StrictIntegerDeserializer.class)
    private Integer version;

    public String getSkuId() { return skuId; }
    public void setSkuId(String skuId) { this.skuId = skuId; }
    public Integer getDelta() { return delta; }
    public void setDelta(Integer delta) { this.delta = delta; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
