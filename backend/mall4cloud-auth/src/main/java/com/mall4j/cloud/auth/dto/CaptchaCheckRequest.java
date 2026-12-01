package com.mall4j.cloud.auth.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

public class CaptchaCheckRequest extends StrictAuthRequest {
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String captchaToken;
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String encryptedPoint;

    public String getCaptchaToken() { return captchaToken; }
    public void setCaptchaToken(String captchaToken) { this.captchaToken = captchaToken; }
    public String getEncryptedPoint() { return encryptedPoint; }
    public void setEncryptedPoint(String encryptedPoint) { this.encryptedPoint = encryptedPoint; }
}
