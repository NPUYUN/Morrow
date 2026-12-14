package com.mall4j.cloud.product.vo;

public class InventoryLedgerVO {
    private String entryId;
    private String skuId;
    private String businessId;
    private String kind;
    private Integer actualDelta;
    private Integer reservedDelta;
    private Integer actualAfter;
    private Integer reservedAfter;
    private String createdAt;
    private String reason;

    public String getEntryId() { return entryId; }
    public void setEntryId(String entryId) { this.entryId = entryId; }
    public String getSkuId() { return skuId; }
    public void setSkuId(String skuId) { this.skuId = skuId; }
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
