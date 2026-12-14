package com.mall4j.cloud.auth.service.sms;


import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Local-only synthetic recipient sink. It queues data in memory and does not contact a carrier. */
public class TestSinkSmsSender implements SmsSender {
    private final Map<String, TestMessage> messages = new ConcurrentHashMap<>();

    @Override public boolean isAvailableFor(String phone) {
        return phone != null && phone.matches("^199000000[0-9]{2}$");
    }

    public TestMessage get(String phone, String requestId) {
        TestMessage message = messages.get(key(phone, requestId));
        if (message == null || message.expiresAtEpochSecond() < Instant.now().getEpochSecond()
                || !message.requestId().equals(requestId)) return null;
        return message;
    }

    @Override public void send(String phone, String code, String requestId) {
        if (!isAvailableFor(phone)) throw new IllegalArgumentException("test sink only accepts synthetic phones");
        if (requestId == null || !requestId.matches("^[A-Za-z0-9_-]{1,80}$")) {
            throw new IllegalArgumentException("invalid local request id");
        }
        messages.put(key(phone, requestId), new TestMessage(phone, code, requestId,
                Instant.now().plusSeconds(600).getEpochSecond()));
    }

    private String key(String phone, String requestId) { return phone + ":" + requestId; }

    @Override public String mode() { return "TEST_SINK_NO_DELIVERY"; }

    public record TestMessage(String phone, String code, String requestId, long expiresAtEpochSecond) {
        @Override public String toString() {
            return "TestMessage{phone='[REDACTED]', code='[REDACTED]', requestId='[REDACTED]', expiresAtEpochSecond="
                    + expiresAtEpochSecond + "}";
        }
    }
}
