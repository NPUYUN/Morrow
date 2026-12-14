package com.mall4j.cloud.api.product.dto;
public record ExchangeSettlementRequest(long userId,long orderItemId,String paymentGroupId) { }
