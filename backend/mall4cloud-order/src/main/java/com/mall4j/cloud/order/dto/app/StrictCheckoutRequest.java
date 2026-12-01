package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.TreeSet;

/** Captures unknown JSON keys so checkout controllers can return a contract error instead of ignoring them. */
public abstract class StrictCheckoutRequest {
    private final TreeSet<String> unknownFields = new TreeSet<>();

    @JsonAnySetter
    public final void captureUnknownField(String name, JsonNode ignoredValue) {
        unknownFields.add(name);
    }

    @JsonIgnore
    public final List<String> getUnknownFields() {
        return List.copyOf(unknownFields);
    }
}
