package com.mall4j.cloud.order.service;

/** Server-selected cart behavior for order creation; never populated from a consumer request. */
public enum CartCleanupPolicy {
    DELETE_PURCHASED_ITEMS,
    NONE
}
