package com.mall4j.cloud.api.product.dto;

import java.io.Serializable;

/** Internal, exactly-once stock restock instruction issued only after trusted refund success. */
public record AftersaleStockRestockDTO(String businessId, Long aftersaleId, Long orderItemId,
                                       Long shopId, Long skuId, Integer quantity, String reason)
        implements Serializable { }
