package com.mall4j.cloud.user.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

public abstract class StrictUserRequest {
    private final List<String> unknownFields = new ArrayList<>();

    @JsonAnySetter
    public void addUnknownField(String name, JsonNode ignored) {
        if (name != null && !unknownFields.contains(name)) unknownFields.add(name);
    }

    public List<String> getUnknownFields() { return List.copyOf(unknownFields); }
}
