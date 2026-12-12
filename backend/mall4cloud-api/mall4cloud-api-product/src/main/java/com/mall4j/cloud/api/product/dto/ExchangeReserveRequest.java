package com.mall4j.cloud.api.product.dto;
public record ExchangeReserveRequest(long userId,long exchangeProductId,long orderItemId,String paymentGroupId,int quantity,int version,long pointsUsed) { }
