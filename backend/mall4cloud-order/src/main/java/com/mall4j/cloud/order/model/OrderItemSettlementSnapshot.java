package com.mall4j.cloud.order.model;

/** Immutable server-side goods-fee allocation for one order line. */
public class OrderItemSettlementSnapshot {
    private Long orderItemId;
    private Long orderId;
    private Long userId;
    private Long shopId;
    private Integer quantity;
    private Long grossGoodsFee;
    private Long paidGoodsFee;
    private String quoteId;
    private String source;
    private String returnPolicySnapshotJson;

    public Long getOrderItemId() { return orderItemId; }
    public void setOrderItemId(Long orderItemId) { this.orderItemId = orderItemId; }
    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getShopId() { return shopId; }
    public void setShopId(Long shopId) { this.shopId = shopId; }
    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer quantity) { this.quantity = quantity; }
    public Long getGrossGoodsFee() { return grossGoodsFee; }
    public void setGrossGoodsFee(Long grossGoodsFee) { this.grossGoodsFee = grossGoodsFee; }
    public Long getPaidGoodsFee() { return paidGoodsFee; }
    public void setPaidGoodsFee(Long paidGoodsFee) { this.paidGoodsFee = paidGoodsFee; }
    public String getQuoteId() { return quoteId; }
    public void setQuoteId(String quoteId) { this.quoteId = quoteId; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getReturnPolicySnapshotJson() { return returnPolicySnapshotJson; }
    public void setReturnPolicySnapshotJson(String returnPolicySnapshotJson) { this.returnPolicySnapshotJson = returnPolicySnapshotJson; }
}
