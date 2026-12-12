package com.mall4j.cloud.auth.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

public class PasswordResetRequest extends StrictAuthRequest {
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String phone;
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String smsRequestId;
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String code;
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String newPassword;

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getSmsRequestId() { return smsRequestId; }
    public void setSmsRequestId(String smsRequestId) { this.smsRequestId = smsRequestId; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getNewPassword() { return newPassword; }
    public void setNewPassword(String newPassword) { this.newPassword = newPassword; }

    @Override public String toString() {
        return "PasswordResetRequest{phone='[REDACTED]', smsRequestId='[REDACTED]', code='[REDACTED]', newPassword='[REDACTED]'}";
    }
}
