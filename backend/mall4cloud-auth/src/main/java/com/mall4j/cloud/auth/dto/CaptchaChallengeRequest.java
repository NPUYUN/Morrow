package com.mall4j.cloud.auth.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

public class CaptchaChallengeRequest extends StrictAuthRequest {
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String captchaType;
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    private String clientNonce;

    public String getCaptchaType() { return captchaType; }
    public void setCaptchaType(String captchaType) { this.captchaType = captchaType; }
    public String getClientNonce() { return clientNonce; }
    public void setClientNonce(String clientNonce) { this.clientNonce = clientNonce; }
}
