package com.mall4j.cloud.auth.service;

import com.anji.captcha.model.common.ResponseModel;
import com.anji.captcha.model.vo.CaptchaVO;
import com.anji.captcha.service.CaptchaService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.auth.dto.CaptchaChallengeRequest;
import com.mall4j.cloud.auth.dto.CaptchaCheckRequest;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CaptchaChallengeServiceTest {
    private static final String ANJI_TOKEN = "anji_private_token";
    private static final String ANJI_KEY = "0123456789abcdef";
    private static final String POINT = "{\"x\":137,\"y\":5}";
    private static final byte[] PNG = new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};

    @Test
    void mapsAnjiChallengeToOpaqueUrlsAndReturnsItsOneTimeVerificationProof() throws Exception {
        CaptchaService anji = mock(CaptchaService.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked") ValueOperations<String, String> values = mock(ValueOperations.class);
        ObjectMapper mapper = new ObjectMapper();
        when(redis.opsForValue()).thenReturn(values);
        String saved = mapper.writeValueAsString(Map.of("anjiToken", ANJI_TOKEN, "secretKey", ANJI_KEY,
                "background", Base64.getEncoder().encodeToString(PNG), "backgroundType", "image/png",
                "piece", Base64.getEncoder().encodeToString(PNG), "pieceType", "image/png"));
        when(values.get(startsWith("morrow:auth:captcha:challenge:"))).thenReturn(saved);

        CaptchaVO generated = new CaptchaVO();
        generated.setToken(ANJI_TOKEN);
        generated.setSecretKey(ANJI_KEY);
        generated.setOriginalImageBase64("data:image/png;base64," + Base64.getEncoder().encodeToString(PNG));
        generated.setJigsawImageBase64("data:image/png;base64," + Base64.getEncoder().encodeToString(PNG));
        when(anji.get(any(CaptchaVO.class))).thenReturn(ResponseModel.successData(generated));
        when(values.setIfAbsent(anyString(), eq("1"), eq(120L), eq(TimeUnit.SECONDS))).thenReturn(true);

        CaptchaChallengeService service = new CaptchaChallengeService(anji, redis, mapper,
                "http://127.0.0.1:5173/api");
        CaptchaChallengeRequest get = new CaptchaChallengeRequest();
        get.setCaptchaType("blockPuzzle");
        get.setClientNonce("consumer-web-1");
        var challenge = service.create(get);

        assertTrue(challenge.backgroundUrl().contains("/mall4cloud_auth/ua/captcha/image/"));
        assertTrue(challenge.pieceUrl().endsWith("/piece"));
        assertFalse(challenge.backgroundUrl().contains(ANJI_TOKEN));
        assertArrayEquals(PNG, service.image(challenge.captchaToken(), "background").bytes());
        assertEquals("image/png", service.image(challenge.captchaToken(), "background").mediaType());

        CaptchaVO checkResult = new CaptchaVO();
        checkResult.setResult(true);
        when(anji.check(any(CaptchaVO.class))).thenReturn(ResponseModel.successData(checkResult));

        CaptchaCheckRequest check = new CaptchaCheckRequest();
        check.setCaptchaToken(challenge.captchaToken());
        check.setEncryptedPoint(CaptchaPointCodec.encryptForTest(challenge.captchaToken(), POINT));
        var proof = service.check(check);

        var submitted = org.mockito.ArgumentCaptor.forClass(CaptchaVO.class);
        verify(anji).check(submitted.capture());
        assertEquals(POINT, decryptForTest(submitted.getValue().getPointJson(), ANJI_KEY));
        assertEquals(CaptchaPointCodec.encryptForAnji(ANJI_TOKEN + "---" + POINT, ANJI_KEY),
                proof.captchaVerification());
        assertTrue(java.time.Instant.parse(proof.expiresAt()).isAfter(java.time.Instant.now()));
    }

    private static String decryptForTest(String value, String key) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "AES"));
        return new String(cipher.doFinal(Base64.getDecoder().decode(value)), StandardCharsets.UTF_8);
    }
}
