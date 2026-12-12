package com.mall4j.cloud.common.response.v1;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** The checked-in API contract is the source of HTTP status and operation certainty. */
@Component
public class V1ErrorCatalog {
    private final Map<String, Entry> entries;

    public V1ErrorCatalog(ObjectMapper mapper) {
        try (var input = new ClassPathResource("api-v1/error-codes-v1.json").getInputStream()) {
            entries = mapper.readValue(input, new TypeReference<>() { });
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to load the public API error catalog", exception);
        }
    }

    public Entry get(String code) {
        return entries.getOrDefault(normalizeLegacy(code), entries.get("A00005"));
    }

    public int status(String code) { return get(code).httpStatus(); }

    public String normalizeLegacy(String code) {
        if (code == null || code.isBlank()) return "A00005";
        return switch (code) {
            case "A01000", "A02000", "A03000" -> "NOT_FOUND";
            case "A03002", "A03003", "A03008", "A03011", "A03012", "A03013", "A03034" -> "ORDER_STATE_CONFLICT";
            case "A03007" -> "ORDER_ALREADY_PAID";
            case "A03024" -> "FORBIDDEN";
            case "A03010" -> "OUT_OF_STOCK";
            default -> entries.containsKey(code) ? code : "A00005";
        };
    }

    public ApiError error(String code, String requestId, List<ApiFieldError> fieldErrors,
                          List<String> relatedIds) {
        String normalized = normalizeLegacy(code);
        Entry entry = get(normalized);
        return new ApiError(normalized, entry.message(), null, requestId,
                new ApiErrorDetails(fieldErrors, relatedIds, entry.retryable(), entry.operationState(),
                        entry.retryAfterSeconds(), entry.recoveryId()));
    }

    public record Entry(int httpStatus, String message, boolean retryable, String operationState,
                        Integer retryAfterSeconds, String recoveryId) { }
}
