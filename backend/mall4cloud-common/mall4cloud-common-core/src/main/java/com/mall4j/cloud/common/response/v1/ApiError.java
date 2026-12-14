package com.mall4j.cloud.common.response.v1;

public record ApiError(String code, String msg, Object data, String requestId, ApiErrorDetails details) { }
