package com.mall4j.cloud.auth.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/** Captures extra write fields so public authentication DTOs can reject them as v1 validation errors. */
public abstract class StrictAuthRequest {
    private final List<String> unknownFields = new ArrayList<>();

    @JsonAnySetter
    public void addUnknownField(String name, JsonNode ignored) {
        if (name != null && !unknownFields.contains(name)) unknownFields.add(name);
    }

    public List<String> getUnknownFields() {
        return List.copyOf(unknownFields);
    }
}
