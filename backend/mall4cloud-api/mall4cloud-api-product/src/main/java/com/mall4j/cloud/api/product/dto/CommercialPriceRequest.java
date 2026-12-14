package com.mall4j.cloud.api.product.dto;
import java.util.List;
public record CommercialPriceRequest(Long userId,Long skuId,int quantity,List<Long> existingOrderItemIds) { }
