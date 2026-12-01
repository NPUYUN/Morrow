package com.mall4j.cloud.auth.service.sms;

/** Default provider: deliberately unavailable until an approved carrier adapter is configured. */
public final class DisabledSmsSender implements SmsSender {
    @Override public boolean isAvailableFor(String phone) { return false; }
    @Override public void send(String phone, String code, String requestId) { throw new IllegalStateException("SMS provider is not configured"); }
    @Override public String mode() { return "DISABLED"; }
}
