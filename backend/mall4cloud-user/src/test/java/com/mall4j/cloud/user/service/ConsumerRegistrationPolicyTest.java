package com.mall4j.cloud.user.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ConsumerRegistrationPolicyTest {
    @Test
    void matchesConsumerPasswordRules() {
        assertNull(ConsumerRegistrationPolicy.validatePassword("19900000001", "Morrow#123"));
        assertNotNull(ConsumerRegistrationPolicy.validatePassword("19900000001", "lettersonly"));
        assertNotNull(ConsumerRegistrationPolicy.validatePassword("19900000001", "19900000001"));
        assertNotNull(ConsumerRegistrationPolicy.validatePassword("19900000001", "A1"));
    }
}
