package com.mall4j.cloud.user.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;

/** Frozen AUTH-008 body. Client IDs, sysType, temporary IDs and image URLs are intentionally absent. */
@Schema(description = "消费者注册")
public class UserRegisterDTO extends StrictUserRequest {
    @JsonDeserialize(using = StrictUserJsonStringDeserializer.class)
    private String userName;
    @JsonDeserialize(using = StrictUserJsonStringDeserializer.class)
    private String password;
    @JsonDeserialize(using = StrictUserJsonStringDeserializer.class)
    private String smsRequestId;
    @JsonDeserialize(using = StrictUserJsonStringDeserializer.class)
    private String smsCode;
    @JsonDeserialize(using = StrictUserJsonStringDeserializer.class)
    private String agreementVersion;
    @JsonDeserialize(using = StrictUserJsonStringDeserializer.class)
    private String nickName;

    public String getUserName() { return userName; }
    public void setUserName(String userName) { this.userName = userName; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public String getSmsRequestId() { return smsRequestId; }
    public void setSmsRequestId(String smsRequestId) { this.smsRequestId = smsRequestId; }
    public String getSmsCode() { return smsCode; }
    public void setSmsCode(String smsCode) { this.smsCode = smsCode; }
    public String getAgreementVersion() { return agreementVersion; }
    public void setAgreementVersion(String agreementVersion) { this.agreementVersion = agreementVersion; }
    public String getNickName() { return nickName; }
    public void setNickName(String nickName) { this.nickName = nickName; }

    @Override public String toString() {
        return "UserRegisterDTO{userName='[REDACTED]', password='[REDACTED]', smsRequestId='[REDACTED]', " +
                "smsCode='[REDACTED]', agreementVersion='" + agreementVersion + "', nickName='[REDACTED]'}";
    }
}
