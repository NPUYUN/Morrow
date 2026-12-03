package com.mall4j.cloud.product.model;

public class InventoryAdjustmentClaim {
    private String requestHash;
    private String resultJson;
    private String status;
    public String getRequestHash() { return requestHash; }
    public void setRequestHash(String requestHash) { this.requestHash = requestHash; }
    public String getResultJson() { return resultJson; }
    public void setResultJson(String resultJson) { this.resultJson = resultJson; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
