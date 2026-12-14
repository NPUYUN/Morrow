package com.mall4j.cloud.order.model;

import java.util.Objects;

/** Per-child allocation captured when the payment group is created. */
public class CheckoutPaymentGroupOrder {
    private Long orderId;
    private Long payableFee;

    public CheckoutPaymentGroupOrder() { }
    public CheckoutPaymentGroupOrder(Long orderId, Long payableFee) {
        this.orderId = orderId;
        this.payableFee = payableFee;
    }

    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public Long getPayableFee() { return payableFee; }
    public void setPayableFee(Long payableFee) { this.payableFee = payableFee; }

    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof CheckoutPaymentGroupOrder that)) return false;
        return Objects.equals(orderId, that.orderId) && Objects.equals(payableFee, that.payableFee);
    }

    @Override public int hashCode() { return Objects.hash(orderId, payableFee); }
}
