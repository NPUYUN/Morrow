package com.mall4j.cloud.auth.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

public class SmsSendRequest extends StrictAuthRequest {
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String phone;
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String scene;
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String captchaVerification;

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getScene() { return scene; }
    public void setScene(String scene) { this.scene = scene; }
    public String getCaptchaVerification() { return captchaVerification; }
    public void setCaptchaVerification(String captchaVerification) { this.captchaVerification = captchaVerification; }

    @Override public String toString() {
        return "SmsSendRequest{phone='[REDACTED]', scene='" + scene + "', captchaVerification='[REDACTED]'}";
    }
}
