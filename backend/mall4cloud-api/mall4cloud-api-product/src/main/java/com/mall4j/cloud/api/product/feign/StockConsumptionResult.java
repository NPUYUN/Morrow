package com.mall4j.cloud.api.product.feign;

import java.util.List;

/** Authoritative result of settling order stock reservations. */
public class StockConsumptionResult {
    private List<OrderResult> orders;

    public List<OrderResult> getOrders() { return orders; }
    public void setOrders(List<OrderResult> orders) { this.orders = orders; }

    public static class OrderResult {
        private String orderId;
        private String status;

        public OrderResult() { }
        public OrderResult(String orderId, String status) {
            this.orderId = orderId;
            this.status = status;
        }
        public String getOrderId() { return orderId; }
        public void setOrderId(String orderId) { this.orderId = orderId; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
    }
}
