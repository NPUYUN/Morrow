package com.mall4j.cloud.api.order.vo;

/** Authoritative, MySQL-backed order counters used by workbench aggregation. */
public class DashboardOrderCountsVO {
    private Long pendingOrders;

    public Long getPendingOrders() { return pendingOrders; }
    public void setPendingOrders(Long pendingOrders) { this.pendingOrders = pendingOrders; }
}
