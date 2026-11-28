package com.mall4j.cloud.auth.manager;

import cn.hutool.core.codec.Base64;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.serializer.RedisSerializer;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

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
        assertEquals(2592000, invokeInt(store, "getAccessTokenExpiresIn", 1));
        assertEquals(2592000, invokeInt(store, "getRefreshTokenExpiresIn", 1));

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
    }

    private int invokeInt(TokenStore store, String methodName, int sysType) throws Exception {
        Method method = TokenStore.class.getDeclaredMethod(methodName, int.class);
        method.setAccessible(true);
        return (int) method.invoke(store, sysType);
    }
}
