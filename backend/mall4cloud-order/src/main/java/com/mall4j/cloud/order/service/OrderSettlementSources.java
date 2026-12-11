package com.mall4j.cloud.order.service;
/** Trusted server-written settlement purposes. Exchange points are separate from CNY deduction. */
public final class OrderSettlementSources {
 private OrderSettlementSources() { }
 public static boolean trusted(String value){return "SERVER_CHECKOUT_SNAPSHOT".equals(value) || "POINT_EXCHANGE_SNAPSHOT".equals(value);}
}
