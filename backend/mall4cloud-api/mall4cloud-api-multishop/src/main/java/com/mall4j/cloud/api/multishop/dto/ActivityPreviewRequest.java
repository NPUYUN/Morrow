package com.mall4j.cloud.api.multishop.dto;
import java.util.List;
public record ActivityPreviewRequest(Long userId,Long skuId,int quantity,List<Long> existingOrderItemIds) { }
