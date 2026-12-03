package com.mall4j.cloud.product.dto.consumer;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.product.dto.StrictProductRequest;
import com.mall4j.cloud.product.util.StrictIntegerDeserializer;
import com.mall4j.cloud.product.util.StrictStringDeserializer;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Versioned reply body; an optional Idempotency-Key header is handled by the controller. */
public class ReviewReplyRequest extends StrictProductRequest {
    @NotBlank @Size(max = 500) @JsonDeserialize(using = StrictStringDeserializer.class)
    private String reply;
    @NotNull @Min(1) @JsonDeserialize(using = StrictIntegerDeserializer.class)
    private Integer version;

    public String getReply() { return reply; }
    public void setReply(String reply) { this.reply = reply; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
