package com.mall4j.cloud.auth.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ConsumerCredentialPolicyTest {

    @Test
    void validatesConsumerPhoneAndPasswordRules() {
        assertTrue(ConsumerCredentialPolicy.isPhone("13800138000"));
        assertFalse(ConsumerCredentialPolicy.isPhone("not-a-phone"));
        assertNull(ConsumerCredentialPolicy.validatePassword("13800138000", "Morrow@2026"));
        assertNotNull(ConsumerCredentialPolicy.validatePassword("13800138000", "lettersOnly"));
        assertNotNull(ConsumerCredentialPolicy.validatePassword("13800138000", "13800138000"));
        assertNotNull(ConsumerCredentialPolicy.validatePassword("13800138000", "A1"));
    }
}
