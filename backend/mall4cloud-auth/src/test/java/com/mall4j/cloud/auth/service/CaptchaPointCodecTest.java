package com.mall4j.cloud.auth.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CaptchaPointCodecTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void decryptsOnlyTheChallengeBoundAuthenticatedPoint() {
        String token = "public-challenge-token-123";
        String encrypted = CaptchaPointCodec.encryptForTest(token, "{\"x\":137,\"y\":5}");

        assertEquals("{\"x\":137,\"y\":5}", CaptchaPointCodec.decrypt(token, encrypted, mapper));
        assertThrows(IllegalArgumentException.class,
                () -> CaptchaPointCodec.decrypt("different-token", encrypted, mapper));
        assertThrows(IllegalArgumentException.class,
                () -> CaptchaPointCodec.decrypt(token, encrypted.substring(0, encrypted.length() - 2) + "AA", mapper));
    }

    @Test
    void rejectsUnknownCoordinatesAndOutOfRangePoints() {
        assertThrows(IllegalArgumentException.class, () -> CaptchaPointCodec.decrypt("token_123",
                CaptchaPointCodec.encryptForTest("token_123", "{\"x\":20,\"y\":5,\"secret\":1}"), mapper));
        assertThrows(IllegalArgumentException.class, () -> CaptchaPointCodec.decrypt("token_123",
                CaptchaPointCodec.encryptForTest("token_123", "{\"x\":401,\"y\":5}"), mapper));
        assertThrows(IllegalArgumentException.class, () -> CaptchaPointCodec.decrypt("token_123",
                CaptchaPointCodec.encryptForTest("token_123", "{\"x\":20.5,\"y\":5}"), mapper));
    }

    @Test
    void convertsValidatedPointIntoAnjiEncryptedInput() {
        String encrypted = CaptchaPointCodec.encryptForAnji("{\"x\":100,\"y\":5}", "0123456789abcdef");
        assertFalse(encrypted.contains("100"));
        assertDoesNotThrow(() -> java.util.Base64.getDecoder().decode(encrypted));
    }
}
