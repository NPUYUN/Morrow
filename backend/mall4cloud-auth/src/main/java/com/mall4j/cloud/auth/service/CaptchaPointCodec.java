package com.mall4j.cloud.auth.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/** Browser challenge-point codec. The server re-encrypts the validated point with Anji's per-challenge key. */
public final class CaptchaPointCodec {
    private static final int IV_BYTES = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    private CaptchaPointCodec() { }

    public static String decrypt(String captchaToken, String encryptedPoint, ObjectMapper mapper) {
        try {
            byte[] packed = Base64.getUrlDecoder().decode(padBase64(encryptedPoint));
            if (packed.length < IV_BYTES + 17 || packed.length > 4096) throw new IllegalArgumentException();
            byte[] iv = Arrays.copyOfRange(packed, 0, IV_BYTES);
            byte[] cipherText = Arrays.copyOfRange(packed, IV_BYTES, packed.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key(captchaToken), "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(captchaToken.getBytes(StandardCharsets.UTF_8));
            String json = new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
            JsonNode point = mapper.readTree(json);
            if (!point.isObject() || point.size() != 2 || !point.has("x") || !point.has("y")
                    || !point.get("x").isIntegralNumber() || !point.get("y").isIntegralNumber()
                    || !point.get("x").canConvertToInt() || !point.get("y").canConvertToInt()) {
                throw new IllegalArgumentException();
            }
            int x = point.get("x").asInt();
            int y = point.get("y").asInt();
            if (x < 0 || x > 400 || y < 0 || y > 40) {
                throw new IllegalArgumentException();
            }
            return mapper.writeValueAsString(point);
        }
        catch (Exception exception) {
            throw new IllegalArgumentException("invalid challenge point", exception);
        }
    }

    /** Test helper implementing the same AES-GCM browser envelope. */
    static String encryptForTest(String captchaToken, String pointJson) {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key(captchaToken), "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(captchaToken.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(pointJson.getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, packed, 0, iv.length);
            System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(packed);
        }
        catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    public static String encryptForAnji(String value, String secretKey) {
        try {
            byte[] key = secretKey.getBytes(StandardCharsets.UTF_8);
            Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
            return Base64.getEncoder().encodeToString(cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        }
        catch (Exception exception) {
            throw new IllegalArgumentException("captcha adapter could not encode point", exception);
        }
    }

    private static byte[] key(String captchaToken) throws Exception {
        if (captchaToken == null || !captchaToken.matches("^[A-Za-z0-9_-]{1,80}$")) throw new IllegalArgumentException();
        return Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(captchaToken.getBytes(StandardCharsets.UTF_8)), 32);
    }

    private static String padBase64(String value) {
        if (value == null || !value.matches("^[A-Za-z0-9_-]{20,4096}$")) throw new IllegalArgumentException();
        return value + "=".repeat((4 - value.length() % 4) % 4);
    }
}
