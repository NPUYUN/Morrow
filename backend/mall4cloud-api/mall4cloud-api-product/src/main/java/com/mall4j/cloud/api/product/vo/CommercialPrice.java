package com.mall4j.cloud.api.product.vo;
public record CommercialPrice(String skuId,String shopId,long basePriceFee,Long memberPriceFee,String memberLevelId,Integer memberPriceVersion,String activityId,Integer activityVersion,Long activityPriceFee,long effectivePriceFee,String priceSource) { }
