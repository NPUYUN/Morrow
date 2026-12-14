package com.mall4j.cloud.api.auth.dto;

/** Internal-only payload; never exposed through the public gateway. */
public class SmsCodeConsumeDTO {
    private String phone;
    private String scene;
    private String requestId;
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
        return "SmsCodeConsumeDTO{phone='[REDACTED]', scene='" + scene + "', requestId='[REDACTED]', code='[REDACTED]'}";
    }
}
