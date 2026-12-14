package com.mall4j.cloud.auth.controller;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SmsClientAddressTest {
    @Test
    void usesTheRightmostGatewayAppendedAddressInsteadOfAnUntrustedForwardedPrefix() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", "198.51.100.77, 203.0.113.19");

        assertEquals("203.0.113.19", SmsController.trustedClientAddress(request));
    }

    @Test
    void directUntrustedPeersCannotChooseTheRateLimitIpWithForwardedHeaders() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.99");
        request.addHeader("X-Forwarded-For", "198.51.100.77");
        assertEquals("203.0.113.99", SmsController.trustedClientAddress(request));
    }

    @Test
    void fallsBackToTheConnectedPeerWhenForwardedHeaderIsMalformed() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.8");
        request.addHeader("X-Forwarded-For", "not-an-ip");

        assertEquals("10.0.0.8", SmsController.trustedClientAddress(request));
    }
}
