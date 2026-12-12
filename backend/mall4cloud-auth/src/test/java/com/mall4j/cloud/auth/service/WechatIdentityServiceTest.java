package com.mall4j.cloud.auth.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class WechatIdentityServiceTest {
    ObjectMapper json=new ObjectMapper();StringRedisTemplate redis=mock(StringRedisTemplate.class);JdbcTemplate jdbc=mock(JdbcTemplate.class);
    WechatIdentityService service=new WechatIdentityService(redis,jdbc,json,mock(SmsCodeService.class),mock(AuthAccountMapper.class));
    @Test void neverAcceptsClientOpenidEvenWhenDisabled() throws Exception {var error=assertThrows(ApiV1Exception.class,()->service.login(json.readTree("{\"code\":\"one-time-code\",\"openid\":\"arbitrary-identity\"}"),"127.0.0.1"));assertEquals("VALIDATION_FAILED",error.getCode());verifyNoInteractions(redis,jdbc);}
    @Test void absentProviderCredentialsCannotIssueAnIdentity() throws Exception {var error=assertThrows(ApiV1Exception.class,()->service.login(json.readTree("{\"code\":\"one-time-code\"}"),"127.0.0.1"));assertEquals("SERVICE_UNAVAILABLE",error.getCode());verifyNoInteractions(redis,jdbc);}
    @Test void enabledWithoutSecretStillMakesNoExternalOrPersistenceCall() throws Exception {ReflectionTestUtils.setField(service,"enabled",true);ReflectionTestUtils.setField(service,"appId","wx1234567890123456");ReflectionTestUtils.setField(service,"secret","");var error=assertThrows(ApiV1Exception.class,()->service.login(json.readTree("{\"code\":\"one-time-code\"}"),"127.0.0.1"));assertEquals("SERVICE_UNAVAILABLE",error.getCode());verifyNoInteractions(redis,jdbc);}
}
