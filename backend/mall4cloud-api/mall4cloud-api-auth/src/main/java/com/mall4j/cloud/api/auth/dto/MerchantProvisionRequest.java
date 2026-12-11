package com.mall4j.cloud.api.auth.dto;
/** Trusted review coordinator only. No initial password leaves the authentication service. */
public record MerchantProvisionRequest(long applicationId,long applicantUserId,long shopId,long merchantUserId,String userName) { }
