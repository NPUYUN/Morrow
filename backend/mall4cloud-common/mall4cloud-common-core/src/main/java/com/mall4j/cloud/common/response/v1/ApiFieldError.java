package com.mall4j.cloud.common.response.v1;

public record ApiFieldError(String field, String code, String message) {
    /** Legacy validation adapters supply a field and message; v1 still requires a field-level code. */
    public ApiFieldError(String field, String message) {
        this(field, "VALIDATION_FAILED", message);
    }
}
