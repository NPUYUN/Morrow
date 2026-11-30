package com.mall4j.cloud.api.product.constant;

/**
 * Shared sale state exposed by the product service and consumed by checkout.
 */
public enum ProductSaleStatusEnum {
    ON_SALE,
    OFF_SHELF,
    SHOP_CLOSED,
    REVIEWING,
    REJECTED,
    CATEGORY_DISABLED,
    DELETED
}
