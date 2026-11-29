package com.mall4j.cloud.auth.service.impl;

import com.anji.captcha.model.common.ResponseModel;
import com.anji.captcha.model.vo.CaptchaVO;
import com.anji.captcha.service.CaptchaService;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.bo.AuthAccountInVerifyBO;
import com.mall4j.cloud.common.security.constant.InputUserNameEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthAccountServiceImplTest {

    private static final String PHONE = "13800138000";
    private static final String BAD_PASSWORD = "Wrong_123";
    private static final String VALID_PROOF = "verified-slider-proof";
    private AuthAccountServiceImpl service;
    private AuthAccountMapper accountMapper;
    private PasswordEncoder passwordEncoder;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> values;
    private CaptchaService captchaService;
    private AtomicBoolean locked;
    private Map<String, Long> counters;

    @BeforeEach
    void setUp() throws Exception {
        service = new AuthAccountServiceImpl();
        accountMapper = mock(AuthAccountMapper.class);
        passwordEncoder = mock(PasswordEncoder.class);
        redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        captchaService = mock(CaptchaService.class);
        locked = new AtomicBoolean(false);
        counters = new HashMap<>();

        setField(service, "authAccountMapper", accountMapper);
        setField(service, "passwordEncoder", passwordEncoder);
        setField(service, "stringRedisTemplate", redis);
        setField(service, "captchaService", captchaService);
        when(redis.opsForValue()).thenReturn(values);
        when(redis.hasKey(argThat(key -> key.startsWith("auth:login:locked:"))))
                .thenAnswer(invocation -> locked.get());
        when(values.get(anyString())).thenAnswer(invocation -> {
            Long value = counters.get(invocation.getArgument(0));
            return value == null ? null : String.valueOf(value);
        });
        doAnswer(invocation -> {
            locked.set(true);
            return null;
        }).when(values).set(anyString(), anyString(), eq(900L), eq(TimeUnit.SECONDS));
        doAnswer(invocation -> {
            String key = invocation.getArgument(0);
            counters.remove(key);
            if (key.startsWith("auth:login:locked:")) locked.set(false);
            return true;
        }).when(redis).delete(anyString());
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenAnswer(invocation -> {
            List<String> keys = invocation.getArgument(1);
            return counters.merge(keys.get(0), 1L, Long::sum);
        });
        ResponseModel passed = mock(ResponseModel.class);
        when(passed.isSuccess()).thenReturn(true);
        when(captchaService.verification(argThat(vo -> vo != null && VALID_PROOF.equals(vo.getCaptchaVerification())))).thenReturn(passed);

        AuthAccountInVerifyBO account = new AuthAccountInVerifyBO();
        account.setUserId(1L);
        account.setUid(2L);
        account.setSysType(0);
        account.setStatus(1);
        account.setPassword("encoded-password");
        when(accountMapper.getAuthAccountInVerifyByInputUserName(2, PHONE, 0)).thenReturn(account);
    }

    @Test
    void locksConsumerAfterFiveWrongPasswordsAndAllowsLoginAfterLockExpires() {
        when(passwordEncoder.matches(BAD_PASSWORD, "encoded-password")).thenReturn(false);
        for (int i = 0; i < 4; i++) {
            String proof = i >= 3 ? VALID_PROOF : null;
            ApiV1Exception error = assertThrows(ApiV1Exception.class,
                    () -> service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, BAD_PASSWORD, 0, "192.0.2.5", proof));
            assertEquals("PASSWORD_INCORRECT", error.getCode());
        }
        ApiV1Exception lockedError = assertThrows(ApiV1Exception.class,
                () -> service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, BAD_PASSWORD, 0, "192.0.2.5", VALID_PROOF));
        assertEquals("ACCOUNT_LOCKED", lockedError.getCode());
        verify(values).set(startsWith("auth:login:locked:0:"), eq("1"), eq(900L), eq(TimeUnit.SECONDS));

        assertEquals("ACCOUNT_LOCKED", assertThrows(ApiV1Exception.class,
                () -> service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, BAD_PASSWORD, 0, "192.0.2.5", VALID_PROOF))
                .getCode());
        verify(accountMapper, times(5)).getAuthAccountInVerifyByInputUserName(2, PHONE, 0);

        // Simulate Redis TTL expiry. A correct password then clears the rolling failure counter.
        locked.set(false);
        when(passwordEncoder.matches("Correct_123", "encoded-password")).thenReturn(true);
        assertTrue(service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, "Correct_123", 0, "192.0.2.5", null)
                .isSuccess());
    }

    @Test
    void requiresAndVerifiesRealChallengeProofAfterThreeFailures() {
        when(passwordEncoder.matches(BAD_PASSWORD, "encoded-password")).thenReturn(false);
        for (int i = 0; i < 3; i++) {
            assertEquals("PASSWORD_INCORRECT", assertThrows(ApiV1Exception.class,
                    () -> service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, BAD_PASSWORD, 0, "192.0.2.6", null))
                    .getCode());
        }

        assertEquals("CAPTCHA_REQUIRED", assertThrows(ApiV1Exception.class,
                () -> service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, BAD_PASSWORD, 0, "192.0.2.6", null))
                .getCode());

        ResponseModel failed = mock(ResponseModel.class);
        when(failed.isSuccess()).thenReturn(false);
        when(captchaService.verification(argThat(vo -> vo != null && "not-a-proof".equals(vo.getCaptchaVerification())))).thenReturn(failed);
        assertEquals("CAPTCHA_INVALID", assertThrows(ApiV1Exception.class,
                () -> service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, BAD_PASSWORD, 0, "192.0.2.6", "not-a-proof"))
                .getCode());
        verify(captchaService).verification(argThat(vo -> vo != null && "not-a-proof".equals(vo.getCaptchaVerification())));

        assertEquals("PASSWORD_INCORRECT", assertThrows(ApiV1Exception.class,
                () -> service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, BAD_PASSWORD, 0, "192.0.2.6", VALID_PROOF))
                .getCode());
        verify(captchaService).verification(argThat(vo -> vo != null && VALID_PROOF.equals(vo.getCaptchaVerification())));
    }

    @Test
    void rejectsDisabledConsumerAccountWithoutCheckingPassword() {
        AuthAccountInVerifyBO disabled = new AuthAccountInVerifyBO();
        disabled.setStatus(0);
        when(accountMapper.getAuthAccountInVerifyByInputUserName(2, PHONE, 0)).thenReturn(disabled);

        assertEquals("ACCOUNT_DISABLED", assertThrows(ApiV1Exception.class,
                () -> service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, "some-password", 0, "192.0.2.7", null))
                .getCode());
        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    @Test
    void rateLimitsTheTwentyFirstAttemptAndKeepsMerchantRulesSeparate() {
        String merchantName = "morrow_demo";
        String wrongMerchantPassword = "Wrong_123";
        AuthAccountInVerifyBO wrongPasswordMerchant = new AuthAccountInVerifyBO();
        wrongPasswordMerchant.setUserId(4L);
        wrongPasswordMerchant.setUid(5L);
        wrongPasswordMerchant.setSysType(1);
        wrongPasswordMerchant.setStatus(1);
        wrongPasswordMerchant.setPassword("merchant-hash");
        when(accountMapper.getAuthAccountInVerifyByInputUserName(
                InputUserNameEnum.USERNAME.value(), merchantName, 1)).thenReturn(wrongPasswordMerchant);
        when(passwordEncoder.matches(wrongMerchantPassword, "merchant-hash")).thenReturn(false);
        for (int i = 0; i < 20; i++) {
            String proof = i >= 3 ? VALID_PROOF : null;
            assertThrows(ApiV1Exception.class,
                    () -> service.getUserInfoInTokenByInputUserNameAndPassword(
                            merchantName, wrongMerchantPassword, 1, "192.0.2.8", proof));
        }

        assertEquals("RATE_LIMITED", assertThrows(ApiV1Exception.class,
                () -> service.getUserInfoInTokenByInputUserNameAndPassword(
                        merchantName, wrongMerchantPassword, 1, "192.0.2.8", VALID_PROOF))
                .getCode());
        verify(accountMapper, times(20)).getAuthAccountInVerifyByInputUserName(
                InputUserNameEnum.USERNAME.value(), merchantName, 1);

        AuthAccountInVerifyBO merchant = new AuthAccountInVerifyBO();
        merchant.setUserId(4L);
        merchant.setUid(5L);
        merchant.setSysType(1);
        merchant.setStatus(1);
        merchant.setPassword("merchant-hash");
        when(accountMapper.getAuthAccountInVerifyByInputUserName(
                InputUserNameEnum.USERNAME.value(), "morrow_shop", 1)).thenReturn(merchant);
        when(passwordEncoder.matches("valid", "merchant-hash")).thenReturn(true);

        assertTrue(service.getUserInfoInTokenByInputUserNameAndPassword("morrow_shop", "valid", 1, "192.0.2.9", null).isSuccess());
        verify(accountMapper).getAuthAccountInVerifyByInputUserName(
                InputUserNameEnum.USERNAME.value(), "morrow_shop", 1);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
