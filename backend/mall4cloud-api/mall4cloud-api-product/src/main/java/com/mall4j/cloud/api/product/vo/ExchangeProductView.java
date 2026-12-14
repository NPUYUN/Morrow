package com.mall4j.cloud.api.product.vo;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.mall4j.cloud.common.serializer.ImgJsonSerializer;
public record ExchangeProductView(String exchangeProductId,String spuId,String skuId,String shopId,String name,String skuName,
 @JsonSerialize(using=ImgJsonSerializer.class) String imgUrl,long pointsRequired,int availableStock,int perUserLimit,int status,int version,int exchangeStock,int reservedStock,int soldStock) { }
