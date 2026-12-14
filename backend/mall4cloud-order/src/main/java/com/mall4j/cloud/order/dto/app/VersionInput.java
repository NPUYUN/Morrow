package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

@JsonIgnoreProperties(ignoreUnknown = false)
public class VersionInput extends StrictCheckoutRequest {
    @JsonDeserialize(using = StrictIntegerIntDeserializer.class)
    private Integer version;
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
