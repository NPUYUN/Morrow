package com.mall4j.cloud.product.model;

/** Idempotency fence for all SKU reservations belonging to one order. */
public class SkuStockLockBatch {
    private Long orderId;
    private String payloadHash;
    private Integer status;

    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public String getPayloadHash() { return payloadHash; }
    public void setPayloadHash(String payloadHash) { this.payloadHash = payloadHash; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
}
