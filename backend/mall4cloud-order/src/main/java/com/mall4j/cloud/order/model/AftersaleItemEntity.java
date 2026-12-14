package com.mall4j.cloud.order.model;

public class AftersaleItemEntity {
    private Long ledgerId;
    private Long aftersaleId;
    private Long orderId;
    private Long orderItemId;
    private Long userId;
    private Integer quantity;
    private Long refundGoodsFee;
    public Long getLedgerId() { return ledgerId; }
    public void setLedgerId(Long ledgerId) { this.ledgerId = ledgerId; }
    public Long getAftersaleId() { return aftersaleId; }
    public void setAftersaleId(Long aftersaleId) { this.aftersaleId = aftersaleId; }
    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public Long getOrderItemId() { return orderItemId; }
    public void setOrderItemId(Long orderItemId) { this.orderItemId = orderItemId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer quantity) { this.quantity = quantity; }
    public Long getRefundGoodsFee() { return refundGoodsFee; }
    public void setRefundGoodsFee(Long refundGoodsFee) { this.refundGoodsFee = refundGoodsFee; }
}
