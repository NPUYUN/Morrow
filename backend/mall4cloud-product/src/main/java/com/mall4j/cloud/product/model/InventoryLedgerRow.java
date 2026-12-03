package com.mall4j.cloud.product.model;

public class InventoryLedgerRow {
    private Long entryId;
    private Long skuId;
    private String businessId;
    private String kind;
    private Integer actualDelta;
    private Integer reservedDelta;
    private Integer actualAfter;
    private Integer reservedAfter;
    private String createdAt;
    private String reason;

    public Long getEntryId() { return entryId; }
    public void setEntryId(Long entryId) { this.entryId = entryId; }
    public Long getSkuId() { return skuId; }
    public void setSkuId(Long skuId) { this.skuId = skuId; }
    public String getBusinessId() { return businessId; }
    public void setBusinessId(String businessId) { this.businessId = businessId; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public Integer getActualDelta() { return actualDelta; }
    public void setActualDelta(Integer actualDelta) { this.actualDelta = actualDelta; }
    public Integer getReservedDelta() { return reservedDelta; }
    public void setReservedDelta(Integer reservedDelta) { this.reservedDelta = reservedDelta; }
    public Integer getActualAfter() { return actualAfter; }
    public void setActualAfter(Integer actualAfter) { this.actualAfter = actualAfter; }
    public Integer getReservedAfter() { return reservedAfter; }
    public void setReservedAfter(Integer reservedAfter) { this.reservedAfter = reservedAfter; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
