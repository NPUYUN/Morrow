package com.mall4j.cloud.auth.service.impl;

import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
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
    private AuthAccountServiceImpl service;
    private AuthAccountMapper accountMapper;
    private PasswordEncoder passwordEncoder;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> values;
    private AtomicBoolean locked;
    private Map<String, Long> counters;

    @BeforeEach
    void setUp() throws Exception {
        service = new AuthAccountServiceImpl();
        accountMapper = mock(AuthAccountMapper.class);
        passwordEncoder = mock(PasswordEncoder.class);
        redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        locked = new AtomicBoolean(false);
        counters = new HashMap<>();

        setField(service, "authAccountMapper", accountMapper);
        setField(service, "passwordEncoder", passwordEncoder);
        setField(service, "stringRedisTemplate", redis);
        when(redis.opsForValue()).thenReturn(values);
        when(redis.hasKey(argThat(key -> key.startsWith("auth:login:locked:"))))
                .thenAnswer(invocation -> locked.get());
        when(redis.getExpire(anyString(), eq(TimeUnit.SECONDS))).thenReturn(900L);
        doAnswer(invocation -> {
            locked.set(true);
            return null;
        }).when(values).set(anyString(), anyString(), eq(900L), eq(TimeUnit.SECONDS));
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenAnswer(invocation -> {
            List<String> keys = invocation.getArgument(1);
            return counters.merge(keys.get(0), 1L, Long::sum);
        });

        AuthAccountInVerifyBO account = new AuthAccountInVerifyBO();
        account.setUserId(1L);
        account.setUid(2L);
        account.setSysType(0);
        account.setStatus(1);
        account.setPassword("encoded-password");
        when(accountMapper.getAuthAccountInVerifyByInputUserName(2, PHONE, 0)).thenReturn(account);
    }

    @Test
    void locksAfterFiveWrongPasswordsAndAllowsLoginAfterLockExpires() {
        when(passwordEncoder.matches("wrong", "encoded-password")).thenReturn(false);
        for (int i = 0; i < 5; i++) {
            assertFalse(service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, "wrong", 0, "192.0.2.5").isSuccess());
        }
        verify(values).set(startsWith("auth:login:locked:0:"), eq("1"), eq(900L), eq(TimeUnit.SECONDS));

        String lockedReason = service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, "wrong", 0, "192.0.2.5").getMsg();
        assertTrue(lockedReason.contains("临时锁定"));
        verify(accountMapper, times(5)).getAuthAccountInVerifyByInputUserName(2, PHONE, 0);

        // Simulate Redis TTL expiry. A correct password then clears the rolling failure counter.
        locked.set(false);
        when(passwordEncoder.matches("correct", "encoded-password")).thenReturn(true);
        assertTrue(service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, "correct", 0, "192.0.2.5").isSuccess());
        verify(redis, times(2)).delete(startsWith("auth:login:fail:0:"));
    }

    @Test
    void rejectsDisabledConsumerAccount() {
        AuthAccountInVerifyBO disabled = new AuthAccountInVerifyBO();
        disabled.setStatus(0);
        when(accountMapper.getAuthAccountInVerifyByInputUserName(2, PHONE, 0)).thenReturn(disabled);

        assertTrue(service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, "some-password", 0, "192.0.2.5")
                .getMsg().contains("已禁用"));
        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    @Test
    void rateLimitsTheTwentyFirstAttemptInThePrincipalWindow() {
        when(passwordEncoder.matches("wrong", "encoded-password")).thenReturn(false);
        for (int i = 0; i < 20; i++) {
            service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, "wrong", 0, "192.0.2.8");
        }

        String response = service.getUserInfoInTokenByInputUserNameAndPassword(PHONE, "wrong", 0, "192.0.2.8").getMsg();

        assertTrue(response.contains("过于频繁"));
        verify(accountMapper, times(5)).getAuthAccountInVerifyByInputUserName(2, PHONE, 0);
    }

    @Test
    void keepsMerchantUsernameLoginOnItsExistingPath() {
        AuthAccountInVerifyBO merchant = new AuthAccountInVerifyBO();
        merchant.setUserId(4L);
        merchant.setUid(5L);
        merchant.setSysType(1);
        merchant.setStatus(1);
        merchant.setPassword("merchant-hash");
        when(accountMapper.getAuthAccountInVerifyByInputUserName(
                InputUserNameEnum.USERNAME.value(), "morrow_demo", 1)).thenReturn(merchant);
        when(passwordEncoder.matches("valid", "merchant-hash")).thenReturn(true);

        assertTrue(service.getUserInfoInTokenByInputUserNameAndPassword("morrow_demo", "valid", 1, "192.0.2.9").isSuccess());
        verify(accountMapper).getAuthAccountInVerifyByInputUserName(
                InputUserNameEnum.USERNAME.value(), "morrow_demo", 1);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
