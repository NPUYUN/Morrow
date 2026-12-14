package com.mall4j.cloud.api.product.vo;

/** Authoritative, MySQL-backed product counters used by workbench aggregation. */
public class DashboardProductCountsVO {
    private Long pendingProducts;

    public Long getPendingProducts() { return pendingProducts; }
    public void setPendingProducts(Long pendingProducts) { this.pendingProducts = pendingProducts; }
}
