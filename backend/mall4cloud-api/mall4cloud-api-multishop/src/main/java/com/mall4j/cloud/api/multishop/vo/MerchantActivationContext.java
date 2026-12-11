package com.mall4j.cloud.api.multishop.vo;
public record MerchantActivationContext(long applicationId,long applicantUserId,long shopId,long merchantUserId,String userName,boolean activated) { }
