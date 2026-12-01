package com.mall4j.cloud.order.mapper;

/** Success and open after-sale holds for one owned order line. */
public class OrderItemRefundTotal {
    private Long orderItemId;
    private Long refundedFee;
    private Integer refundedQuantity;
    private Long reservedFee;
    private Integer reservedQuantity;

    public Long getOrderItemId() { return orderItemId; }
    public void setOrderItemId(Long orderItemId) { this.orderItemId = orderItemId; }
    public Long getRefundedFee() { return refundedFee; }
    public void setRefundedFee(Long refundedFee) { this.refundedFee = refundedFee; }
    public Integer getRefundedQuantity() { return refundedQuantity; }
    public void setRefundedQuantity(Integer refundedQuantity) { this.refundedQuantity = refundedQuantity; }
    public Long getReservedFee() { return reservedFee; }
    public void setReservedFee(Long reservedFee) { this.reservedFee = reservedFee; }
    public Integer getReservedQuantity() { return reservedQuantity; }
    public void setReservedQuantity(Integer reservedQuantity) { this.reservedQuantity = reservedQuantity; }
}
