package com.mall4j.cloud.common.response.v1;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiErrorDetails(
        List<ApiFieldError> fieldErrors,
        List<String> relatedIds,
        boolean retryable,
        String operationState,
        Integer retryAfterSeconds,
        String recoveryId) { }
