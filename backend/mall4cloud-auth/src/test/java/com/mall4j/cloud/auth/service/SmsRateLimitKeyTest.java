package com.mall4j.cloud.auth.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SmsRateLimitKeyTest {
    private static final String HMAC_SECRET = "test-only-high-entropy-hmac-key-value-0001";

    @Test
    void cooldownAndHourlyAndDailyCapsArePhoneWideWhileIpCapsUseTheClientIp() {
        List<String> register = SmsCodeService.rateKeys("19900000001", "REGISTER", "127.0.0.1", HMAC_SECRET);
        List<String> reset = SmsCodeService.rateKeys("19900000001", "RESET_PASSWORD", "127.0.0.1", HMAC_SECRET);
        List<String> otherPhone = SmsCodeService.rateKeys("19900000002", "REGISTER", "127.0.0.1", HMAC_SECRET);
        List<String> otherIp = SmsCodeService.rateKeys("19900000001", "REGISTER", "127.0.0.2", HMAC_SECRET);

        assertEquals(register.get(0), reset.get(0));
        assertEquals(register.get(1), reset.get(1));
        assertEquals(register.get(2), reset.get(2));
        assertNotEquals(register.get(0), otherPhone.get(0));
        assertNotEquals(register.get(3), otherIp.get(3));
        assertFalse(String.join("\n", register).contains("19900000001"));
        assertFalse(String.join("\n", register).contains("127.0.0.1"));
    }
}
