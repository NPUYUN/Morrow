package com.mall4j.cloud.auth.service;

import com.anji.captcha.model.common.ResponseModel;
import com.anji.captcha.model.vo.CaptchaVO;
import com.anji.captcha.service.CaptchaService;
import com.mall4j.cloud.auth.dto.SmsCodeConsumeRequest;
import com.mall4j.cloud.auth.dto.SmsSendRequest;
import com.mall4j.cloud.auth.service.sms.TestSinkSmsSender;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SmsCodeServiceTest {
    private static final String HMAC = "test-only-high-entropy-hmac-key-value-0001";

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void validAnjiProofCreatesPhoneSceneBoundCodeAndConsumptionIsOneTime() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        CaptchaService captcha = mock(CaptchaService.class);
        TestSinkSmsSender sender = new TestSinkSmsSender();
        @SuppressWarnings("unchecked") ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), eq("1"), eq(10L), eq(TimeUnit.MINUTES))).thenReturn(true);
        ResponseModel verified = mock(ResponseModel.class);
        when(verified.isSuccess()).thenReturn(true);
        when(captcha.verification(any(CaptchaVO.class))).thenReturn(verified);

        AtomicInteger scriptCalls = new AtomicInteger();
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenAnswer(invocation ->
                scriptCalls.incrementAndGet() == 4 ? -1L : 1L);

        SmsCodeService service = new SmsCodeService(redis, captcha, sender, HMAC);
        SmsCodeService.SendOutcome outcome = service.send(smsRequest(), "127.0.0.1");
        assertEquals(60, outcome.result().cooldownSeconds());
        assertEquals(600, outcome.result().expiresIn());
        assertEquals("TEST_SINK_NO_DELIVERY", outcome.mode());
        TestSinkSmsSender.TestMessage message = sender.get("19900000001", outcome.result().requestId());
        assertNotNull(message);
        assertTrue(message.code().matches("^[0-9]{6}$"));
        assertFalse(outcome.result().toString().contains(message.code()));

        SmsCodeConsumeRequest consume = new SmsCodeConsumeRequest();
        consume.setPhone("19900000001");
        consume.setScene("REGISTER");
        consume.setRequestId(outcome.result().requestId());
        consume.setCode(message.code());
        service.consume(consume);
        ApiV1Exception replay = assertThrows(ApiV1Exception.class, () -> service.consume(consume));
        assertEquals("SMS_CODE_INVALID", replay.getCode());
        assertEquals(4, scriptCalls.get());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void invalidAnjiProofNeverCreatesOrSendsSmsCode() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        CaptchaService captcha = mock(CaptchaService.class);
        TestSinkSmsSender sender = spy(new TestSinkSmsSender());
        @SuppressWarnings("unchecked") ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), eq("1"), eq(10L), eq(TimeUnit.MINUTES))).thenReturn(true);
        ResponseModel rejected = mock(ResponseModel.class);
        when(rejected.isSuccess()).thenReturn(false);
        when(captcha.verification(any(CaptchaVO.class))).thenReturn(rejected);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(1L);

        SmsCodeService service = new SmsCodeService(redis, captcha, sender, HMAC);
        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.send(smsRequest(), "127.0.0.1"));

        assertEquals("CAPTCHA_INVALID", error.getCode());
        verify(redis, never()).execute(any(RedisScript.class), anyList(), any(Object[].class));
        verify(sender, never()).send(anyString(), anyString(), anyString());
    }

    private static SmsSendRequest smsRequest() {
        SmsSendRequest request = new SmsSendRequest();
        request.setPhone("19900000001");
        request.setScene("REGISTER");
        request.setCaptchaVerification("opaque-valid-proof");
        return request;
    }

    @Test void absentSceneIsAFieldRejectionRatherThanANullPointerFailure() {
        var service = new SmsCodeService(mock(StringRedisTemplate.class), mock(CaptchaService.class), new TestSinkSmsSender(), HMAC);
        SmsSendRequest request = smsRequest(); request.setScene(null);
        assertEquals("VALIDATION_FAILED", assertThrows(ApiV1Exception.class, () -> service.send(request, "127.0.0.1")).getCode());
        var consume = new SmsCodeConsumeRequest(); consume.setPhone("19900000001");
        assertEquals("SMS_CODE_INVALID", assertThrows(ApiV1Exception.class, () -> service.consume(consume)).getCode());
    }
}
