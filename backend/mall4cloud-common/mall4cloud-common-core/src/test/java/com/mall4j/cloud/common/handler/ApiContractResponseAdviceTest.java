package com.mall4j.cloud.common.handler;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApiContractResponseAdviceTest {
    @Test
    void mapsOnlyKnownLegacyConsumerLoginMessagesToContractErrors() {
        String path = "/mall4cloud_auth/ua/login";
        assertEquals("PASSWORD_INCORRECT", ApiContractResponseAdvice.loginFailureCode(path, "A00001", "用户名或密码不正确"));
        assertEquals("ACCOUNT_LOCKED", ApiContractResponseAdvice.loginFailureCode(path, "A00001", "密码错误次数过多，请15分钟后再试"));
        assertEquals("RATE_LIMITED", ApiContractResponseAdvice.loginFailureCode(path, "A00001", "登录请求过于频繁，请稍后再试"));
        assertEquals("A00001", ApiContractResponseAdvice.loginFailureCode("/mall4cloud_order/a/checkout/submit", "A00001", "用户名或密码不正确"));
        assertEquals("A00004", ApiContractResponseAdvice.loginFailureCode(path, "A00004", "未登录"));
    }
}
