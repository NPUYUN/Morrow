package com.mall4j.cloud.auth.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LoginCredentialPolicyTest {

    @Test
    void acceptsTheThreeSeparateCredentialRules() {
        assertNull(LoginCredentialPolicy.validatePrincipal("13800138000", 0));
        assertNull(LoginCredentialPolicy.validateCredentials("13800138000", "Morrow@2026", 0));

        assertNull(LoginCredentialPolicy.validatePrincipal("morrow_shop", 1));
        assertNull(LoginCredentialPolicy.validateCredentials("morrow_shop", "Shop_2026", 1));
        assertNull(LoginCredentialPolicy.validatePrincipal("morrow_admin", 2));
        assertNull(LoginCredentialPolicy.validateCredentials("morrow_admin", "PlatformPass", 2));
    }

    @Test
    void rejectsCrossNamespaceFormatsAndUnsupportedSystemTypes() {
        assertNotNull(LoginCredentialPolicy.validatePrincipal("morrow_shop", 0));
        assertNotNull(LoginCredentialPolicy.validatePrincipal("123456", 1));
        assertNotNull(LoginCredentialPolicy.validateCredentials("morrow_shop", "1234", 1));
        assertNotNull(LoginCredentialPolicy.validateCredentials("morrow_shop", "short", 2));
        assertFalse(LoginCredentialPolicy.supports(-1));
        assertFalse(LoginCredentialPolicy.supports(3));
    }
}
