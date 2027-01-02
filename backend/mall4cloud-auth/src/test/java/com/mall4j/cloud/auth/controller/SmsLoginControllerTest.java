package com.mall4j.cloud.auth.controller;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.vo.TokenInfoVO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.auth.dto.SmsCodeConsumeRequest;
import com.mall4j.cloud.auth.manager.TokenStore;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.auth.service.SmsCodeService;
import com.mall4j.cloud.auth.service.ConsumerLoginIssuer;
import org.springframework.jdbc.core.JdbcTemplate;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.bo.AuthAccountInVerifyBO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
public class SmsLoginControllerTest {
    final SmsCodeService sms=mock(SmsCodeService.class);final AuthAccountMapper accounts=mock(AuthAccountMapper.class);
    final TokenStore tokens=mock(TokenStore.class);final PermissionFeignClient permissions=mock(PermissionFeignClient.class);
    final StringRedisTemplate redis=mock(StringRedisTemplate.class);final ObjectMapper json=new ObjectMapper();
    final SmsLoginController controller=new SmsLoginController(sms,accounts,new ConsumerLoginIssuer(tokens,mock(JdbcTemplate.class)),permissions,redis);
    private com.fasterxml.jackson.databind.JsonNode body() throws Exception{return json.readTree("{\"phone\":\"19900000001\",\"smsRequestId\":\"sms-login-fixture-001\",\"code\":\"123456\"}");}
    private void ready(int status){doReturn(1L).when(redis).execute(any(RedisScript.class),anyList());var account=new AuthAccountInVerifyBO();account.setUid(11L);account.setUserId(7L);account.setSysType(0);account.setStatus(status);when(accounts.getAuthAccountInVerifyByInputUserName(2,"19900000001",0)).thenReturn(account);when(permissions.clearUserPermissionsCache(any())).thenReturn(ServerResponseEntity.success());when(tokens.storeAndGetVo(any())).thenReturn(new TokenInfoVO());}
    @Test void consumesOnlyLoginOtpAndIssuesTheExistingConsumerIdentity() throws Exception {
        ready(1);
        var http = new MockHttpServletRequest();
        http.addHeader("User-Agent","Mozilla/5.0 (iPhone) Version/18.0 Mobile Safari/605");
        controller.login(body(),http);
        var proof=ArgumentCaptor.forClass(SmsCodeConsumeRequest.class);verify(sms).consume(proof.capture());assertEquals("LOGIN",proof.getValue().getScene());assertEquals("19900000001",proof.getValue().getPhone());
        verify(tokens).storeAndGetVo(argThat(identity->identity.getUid()==11 && identity.getUserId()==7 && identity.getSysType()==0
                && "MOBILE".equals(identity.getLoginChannel()) && identity.getLoginTimeMillis()!=null));
    }
    @Test void disabledConsumerCannotGetASession() throws Exception {ready(0);assertEquals("ACCOUNT_DISABLED",assertThrows(ApiV1Exception.class,()->controller.login(body(),new MockHttpServletRequest())).getCode());verifyNoInteractions(tokens);}
    @Test void passwordLockCannotBeBypassedBySmsLogin() throws Exception {doReturn(1L).when(redis).execute(any(RedisScript.class),anyList());when(redis.hasKey(startsWith("auth:login:locked:0:"))).thenReturn(true);assertEquals("ACCOUNT_LOCKED",assertThrows(ApiV1Exception.class,()->controller.login(body(),new MockHttpServletRequest())).getCode());verifyNoInteractions(sms,accounts,tokens);}
    @Test void identityAndOpenidCannotBeSuppliedAsLoginProof() throws Exception {var input=(com.fasterxml.jackson.databind.node.ObjectNode)body();input.put("openid","untrusted");assertThrows(ApiV1Exception.class,()->controller.login(input,new MockHttpServletRequest()));verifyNoInteractions(sms,accounts,tokens);}
    @Test void unavailableRateStoreFailsClosedBeforeOtpOrToken() throws Exception {when(redis.execute(any(RedisScript.class),anyList())).thenThrow(new IllegalStateException());assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,()->controller.login(body(),new MockHttpServletRequest())).getCode());verifyNoInteractions(sms,accounts,tokens);}
}
