package com.mall4j.cloud.product.dto.consumer;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** Optimistic version required by the consumer review delete operation. */
public class ReviewDeleteRequest {
    @NotNull
    @Min(1)
    private Integer version;

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }
}
