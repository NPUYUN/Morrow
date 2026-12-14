package com.mall4j.cloud.auth.service.sms;

/** Outbound SMS port. A sender must fail closed when no provider is configured. */
public interface SmsSender {
    boolean isAvailableFor(String phone);
    void send(String phone, String code, String requestId);
    String mode();
}
