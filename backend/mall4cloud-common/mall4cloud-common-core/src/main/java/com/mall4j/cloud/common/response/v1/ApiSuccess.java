package com.mall4j.cloud.common.response.v1;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/** Public v1 success envelope. Internal Feign calls continue to use ServerResponseEntity. */
public record ApiSuccess<T>(String code, T data, String msg, String requestId, Instant serverTime) {
    public static <T> ApiSuccess<T> of(T data, String requestId) {
        return new ApiSuccess<>("00000", data, "ok", requestId, Instant.now());
    }
}
