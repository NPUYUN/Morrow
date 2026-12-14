package com.mall4j.cloud.auth.dto;

public record SmsSendResult(String requestId, int cooldownSeconds, int expiresIn) { }
