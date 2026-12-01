package com.mall4j.cloud.product.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/** Enforces the frozen request schemas' additionalProperties=false rule. */
public abstract class StrictProductRequest {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unknown product request field: " + name);
    }
}
