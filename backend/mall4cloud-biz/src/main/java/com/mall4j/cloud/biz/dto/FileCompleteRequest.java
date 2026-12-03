package com.mall4j.cloud.biz.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import java.util.HashMap;
import java.util.Map;

public class FileCompleteRequest {
    @NotBlank @Pattern(regexp = "[0-9a-f]{64}")
    @JsonDeserialize(using = StrictFileStringDeserializer.class) private String sha256;
    private final Map<String, Object> unknownFields = new HashMap<>();
    @JsonAnySetter public void putUnknown(String name, Object value) { unknownFields.put(name, value); }
    public boolean hasUnknownFields() { return !unknownFields.isEmpty(); }
    public String getSha256() { return sha256; }
    public void setSha256(String sha256) { this.sha256 = sha256; }
}
