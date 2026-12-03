package com.mall4j.cloud.api.order.vo;

import java.io.Serializable;

/** Immutable stock restoration authorized by the order-side successful refund transaction. */
public record AftersaleRestockAuthorizationVO(String businessId, Long aftersaleId, Long orderItemId,
                                              Long shopId, Long skuId, Integer quantity, String status)
        implements Serializable { }
