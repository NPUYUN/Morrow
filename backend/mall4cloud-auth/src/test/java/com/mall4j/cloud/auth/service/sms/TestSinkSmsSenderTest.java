package com.mall4j.cloud.auth.service.sms;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TestSinkSmsSenderTest {
    @Test
    void acceptsOnlySyntheticTestNumbersAndLabelsNoDelivery() {
        TestSinkSmsSender sender = new TestSinkSmsSender();
        assertTrue(sender.isAvailableFor("19900000001"));
        assertFalse(sender.isAvailableFor("13800138000"));
        assertEquals("TEST_SINK_NO_DELIVERY", sender.mode());
        assertThrows(IllegalArgumentException.class, () -> sender.send("13800138000", "123456", "request_1"));
    }

    @Test
    void codeCanOnlyBeReadWithItsExactLocalRequestId() {
        TestSinkSmsSender sender = new TestSinkSmsSender();
        sender.send("19900000001", "246810", "request_1");
        sender.send("19900000001", "135790", "request_2");
        assertEquals("246810", sender.get("19900000001", "request_1").code());
        assertEquals("135790", sender.get("19900000001", "request_2").code());
        assertFalse(sender.get("19900000001", "request_1").toString().contains("246810"));
    }
}
