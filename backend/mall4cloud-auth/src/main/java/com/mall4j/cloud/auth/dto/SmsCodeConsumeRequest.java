package com.mall4j.cloud.auth.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

public class SmsCodeConsumeRequest {
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String phone;
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String scene;
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String requestId;
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String code;

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getScene() { return scene; }
    public void setScene(String scene) { this.scene = scene; }
    public String getRequestId() { return requestId; }
    public void setRequestId(String requestId) { this.requestId = requestId; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }

    @Override public String toString() {
        return "SmsCodeConsumeRequest{phone='[REDACTED]', scene='" + scene + "', requestId='[REDACTED]', code='[REDACTED]'}";
    }
}
