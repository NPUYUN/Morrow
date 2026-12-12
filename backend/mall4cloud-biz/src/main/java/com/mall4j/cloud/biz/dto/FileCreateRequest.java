package com.mall4j.cloud.biz.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.HashMap;
import java.util.Map;

public class FileCreateRequest {
    @NotBlank @Pattern(regexp = "AVATAR|PRODUCT|REVIEW|AFTERSALE|AFTERSALE_INSPECTION|SHOP_QUALIFICATION|SHOP_BANNER|INVOICE")
    @JsonDeserialize(using = StrictFileStringDeserializer.class) private String scene;
    @Pattern(regexp = "[1-9][0-9]{0,18}")
    @JsonDeserialize(using = StrictFileStringDeserializer.class) private String contextId;
    @NotBlank @Size(max = 200) @JsonDeserialize(using = StrictFileStringDeserializer.class) private String fileName;
    @NotBlank @Size(max = 100) @JsonDeserialize(using = StrictFileStringDeserializer.class) private String contentType;
    @NotNull @Min(1) @JsonDeserialize(using = StrictFileSizeDeserializer.class) private Long size;
    @NotBlank @Pattern(regexp = "[0-9a-f]{64}") @JsonDeserialize(using = StrictFileStringDeserializer.class) private String sha256;
    private final Map<String, Object> unknownFields = new HashMap<>();
    @JsonAnySetter public void putUnknown(String name, Object value) { unknownFields.put(name, value); }
    public boolean hasUnknownFields() { return !unknownFields.isEmpty(); }
    public String getScene() { return scene; }
    public void setScene(String scene) { this.scene = scene; }
    public String getContextId() { return contextId; }
    public void setContextId(String contextId) { this.contextId = contextId; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public Long getSize() { return size; }
    public void setSize(Long size) { this.size = size; }
    public String getSha256() { return sha256; }
    public void setSha256(String sha256) { this.sha256 = sha256; }
}
