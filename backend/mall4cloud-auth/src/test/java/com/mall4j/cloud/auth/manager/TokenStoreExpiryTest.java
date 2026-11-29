package com.mall4j.cloud.auth.manager;

import cn.hutool.core.codec.Base64;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.bo.TokenInfoBO;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.core.script.RedisScript;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TokenStoreExpiryTest {

    @Test
    void appliesConsumerAndEmployeeTokenLifetimesWithServerSideAccessExpiry() throws Exception {
        RedisTemplate<Object, Object> redis = mock(RedisTemplate.class);
        StringRedisTemplate stringRedis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<Object, Object> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        TokenStore store = new TokenStore(redis, mock(RedisSerializer.class), stringRedis);
        assertEquals(1800, invokeInt(store, "getAccessTokenExpiresIn", 0));
        assertEquals(604800, invokeInt(store, "getRefreshTokenExpiresIn", 0));
        assertEquals(1800, invokeInt(store, "getAccessTokenExpiresIn", 1));
        assertEquals(604800, invokeInt(store, "getRefreshTokenExpiresIn", 1));
        assertEquals(1800, invokeInt(store, "getAccessTokenExpiresIn", 2));
        assertEquals(604800, invokeInt(store, "getRefreshTokenExpiresIn", 2));

        String rawToken = "0123456789abcdef0123456789abcdef";
        String encoded = Base64.encode(rawToken + System.currentTimeMillis() + "0");
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setSysType(0);
        when(values.get(store.getAccessKey(rawToken))).thenReturn(identity);
        String expiryKey = CacheNames.ACCESS + ":expires:" + rawToken;
        when(stringRedis.hasKey(expiryKey)).thenReturn(false);
        assertFalse(store.getUserInfoByAccessToken(encoded, true).isSuccess());

        when(stringRedis.hasKey(expiryKey)).thenReturn(true);
        assertTrue(store.getUserInfoByAccessToken(encoded, true).isSuccess());

        // The envelope's system type must match the authoritative Redis session record.
        String changedSystemType = Base64.encode(rawToken + System.currentTimeMillis() + "1");
        assertFalse(store.getUserInfoByAccessToken(changedSystemType, true).isSuccess());

        UserInfoInTokenBO employeeIdentity = new UserInfoInTokenBO();
        employeeIdentity.setSysType(1);
        when(values.get(store.getAccessKey(rawToken))).thenReturn(employeeIdentity);
        String employeeToken = Base64.encode(rawToken + System.currentTimeMillis() + "1");
        when(stringRedis.hasKey(expiryKey)).thenReturn(false);
        assertFalse(store.getUserInfoByAccessToken(employeeToken, true).isSuccess());
        when(stringRedis.hasKey(expiryKey)).thenReturn(true);
        assertTrue(store.getUserInfoByAccessToken(employeeToken, true).isSuccess());
    }

    @Test
    void refreshOutlivesAccessAndReturnsTheSameAuthoritativeSystemIdentity() {
        for (int sysType : new int[]{0, 1, 2}) {
            RefreshFixture fixture = new RefreshFixture(sysType);
            fixture.rotationResult(1L);

            ServerResponseEntity<TokenInfoBO> response = fixture.store.refreshToken(fixture.refreshEnvelope);

            assertTrue(response.isSuccess());
            assertEquals(sysType, response.getData().getSysType());
            assertEquals(1800, response.getData().getExpiresIn());
            assertEquals(604800, response.getData().getRefreshExpiresIn());
            assertNotEquals(fixture.refreshEnvelope, response.getData().getRefreshToken());
            assertNotNull(response.getData().getAccessToken());
            // Access data and its 30-minute expiry marker have already expired. A live,
            // seven-day refresh record must independently authorize this rotation.
            verify(fixture.values, never()).get(fixture.store.getAccessKey(fixture.rawAccess));
            verify(fixture.strings, never()).hasKey(CacheNames.ACCESS + ":expires:" + fixture.rawAccess);
        }
    }

    @Test
    void refreshRejectsTheLosingRotationOrAConcurrentRevocation() {
        RefreshFixture fixture = new RefreshFixture(2);
        fixture.rotationResult(0L);

        ApiV1Exception exception = assertThrows(ApiV1Exception.class,
                () -> fixture.store.refreshToken(fixture.refreshEnvelope));

        assertEquals("A00009", exception.getCode());
        verify(fixture.redis, never()).executePipelined(any(org.springframework.data.redis.core.RedisCallback.class));
    }

    @Test
    void refreshRejectsMissingOrDifferentSystemIdentityWithoutIssuingAReplacement() {
        RefreshFixture fixture = new RefreshFixture(1);
        when(fixture.values.get(fixture.identityKey)).thenReturn(null);
        assertEquals("A00009", assertThrows(ApiV1Exception.class,
                () -> fixture.store.refreshToken(fixture.refreshEnvelope)).getCode());

        fixture.identity.setSysType(2);
        when(fixture.values.get(fixture.identityKey)).thenReturn(fixture.identity);
        assertEquals("A00009", assertThrows(ApiV1Exception.class,
                () -> fixture.store.refreshToken(fixture.refreshEnvelope)).getCode());
        verify(fixture.strings, never()).execute(any(RedisScript.class),
                any(RedisSerializer.class), isNull(), anyList(), any(Object[].class));
    }

    @Test
    void invalidRefreshTokensUseTheNamedUnauthorizedContractError() {
        TokenStore store = new TokenStore(mock(RedisTemplate.class), mock(RedisSerializer.class),
                mock(StringRedisTemplate.class));

        ApiV1Exception exception = assertThrows(ApiV1Exception.class, () -> store.refreshToken("malformed"));

        assertEquals("A00009", exception.getCode());
    }

    private int invokeInt(TokenStore store, String methodName, int sysType) throws Exception {
        Method method = TokenStore.class.getDeclaredMethod(methodName, int.class);
        method.setAccessible(true);
        return (int) method.invoke(store, sysType);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static final class RefreshFixture {
        final RedisTemplate<Object, Object> redis = mock(RedisTemplate.class);
        final StringRedisTemplate strings = mock(StringRedisTemplate.class);
        final ValueOperations<Object, Object> values = mock(ValueOperations.class);
        final ValueOperations<String, String> stringValues = mock(ValueOperations.class);
        final RedisSerializer<Object> serializer = mock(RedisSerializer.class);
        final TokenStore store = new TokenStore(redis, serializer, strings);
        final UserInfoInTokenBO identity = new UserInfoInTokenBO();
        final String rawRefresh = "1123456789abcdef0123456789abcdef";
        final String rawAccess = "0123456789abcdef0123456789abcdef";
        final String identityKey = CacheNames.REFRESH_TO_ACCESS + "identity:" + rawRefresh;
        final String refreshEnvelope;

        RefreshFixture(int sysType) {
            refreshEnvelope = Base64.encode(rawRefresh + System.currentTimeMillis() + sysType);
            identity.setSysType(sysType);
            identity.setUid(101L);
            identity.setUserId(201L);
            when(redis.opsForValue()).thenReturn(values);
            when(strings.opsForValue()).thenReturn(stringValues);
            when(strings.hasKey(CacheNames.REFRESH_TO_ACCESS + ":expires:" + rawRefresh)).thenReturn(true);
            when(stringValues.get(store.getRefreshToAccessKey(rawRefresh))).thenReturn(rawAccess);
            when(values.get(identityKey)).thenReturn(identity);
            when(serializer.serialize(identity)).thenReturn("synthetic-identity".getBytes(StandardCharsets.UTF_8));
        }

        void rotationResult(long result) {
            doReturn(result).when(strings).execute(any(RedisScript.class),
                    any(RedisSerializer.class), isNull(), anyList(), any(Object[].class));
        }
    }
}
