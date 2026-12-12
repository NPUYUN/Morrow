package com.mall4j.cloud.common.exception;

import com.mall4j.cloud.common.response.v1.ApiFieldError;

import java.util.List;

/** Use this for a known, definite business rejection that has a named API v1 error code. */
public final class ApiV1Exception extends RuntimeException {
    private final String code;
    private final List<ApiFieldError> fieldErrors;
    private final List<String> relatedIds;

    private ApiV1Exception(String code, List<ApiFieldError> fieldErrors, List<String> relatedIds) {
        super("API v1 business rejection: " + code);
        this.code = code;
        this.fieldErrors = List.copyOf(fieldErrors);
        this.relatedIds = List.copyOf(relatedIds);
    }

    public static ApiV1Exception rejected(String code) {
        return new ApiV1Exception(code, List.of(), List.of());
    }

    public static ApiV1Exception fieldError(String code, String field, String message) {
        String safeField = field == null ? "" : field.replaceAll("[^A-Za-z0-9_.\\[\\]-]", "");
        String safeMessage = message == null ? "" : message.replaceAll("[\\p{Cntrl}]", " ").trim();
        if (safeMessage.length() > 200) safeMessage = safeMessage.substring(0, 200);
        return new ApiV1Exception(code, safeField.isBlank() ? List.of() : List.of(new ApiFieldError(safeField, code, safeMessage)), List.of());
    }

    public static ApiV1Exception relatedIds(String code, List<String> relatedIds) {
        return new ApiV1Exception(code, List.of(), relatedIds == null ? List.of() : relatedIds.stream().limit(50).toList());
    }

    public String getCode() { return code; }
    public List<ApiFieldError> getFieldErrors() { return fieldErrors; }
    public List<String> getRelatedIds() { return relatedIds; }
}
