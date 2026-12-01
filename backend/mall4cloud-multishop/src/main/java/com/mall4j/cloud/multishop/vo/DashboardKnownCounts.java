package com.mall4j.cloud.multishop.vo;

/** Partial counts backed by complete, authoritative domains; not a public Dashboard response. */
public record DashboardKnownCounts(int pendingOrders, int pendingProducts) { }
