package com.mall4j.cloud.api.product.vo;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.mall4j.cloud.common.serializer.ImgJsonSerializer;
public record ConsumerProductCardVO(String sourceId,String spuId,String shopId,String spuName,long priceFee,
 @JsonSerialize(using=ImgJsonSerializer.class) String mainImgUrl,boolean hasStock) { }
