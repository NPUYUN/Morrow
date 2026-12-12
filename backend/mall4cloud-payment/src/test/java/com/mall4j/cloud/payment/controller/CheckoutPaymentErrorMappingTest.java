package com.mall4j.cloud.payment.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentException;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentAttemptService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CheckoutPaymentErrorMappingTest {
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void explicitChannelRefusalUsesAFrontendReadableTopLevelCode() throws Exception {
        CheckoutPaymentController controller = new CheckoutPaymentController();

        JsonNode response = objectMapper.valueToTree(controller.paymentError(
                new CheckoutPaymentException("PAYMENT_CHANNEL_UNAVAILABLE", "支付渠道暂不可用")));

        assertEquals("PAYMENT_CHANNEL_UNAVAILABLE", response.path("code").asText());
        assertEquals("PAYMENT_CHANNEL_UNAVAILABLE", response.path("data").path("reason").asText());
    }

    @AfterEach
    void clearAuthContext() { AuthUserContext.clean(); }

    @Test
    void paymentHttpJsonExposesChannelRefusalAsTheTopLevelCode() throws Exception {
        CheckoutPaymentAttemptService service = mock(CheckoutPaymentAttemptService.class);
        CheckoutPaymentController controller = new CheckoutPaymentController();
        ReflectionTestUtils.setField(controller, "paymentService", service);
        when(service.getGroup(7L, "group-1"))
                .thenThrow(new CheckoutPaymentException("PAYMENT_CHANNEL_UNAVAILABLE", "支付渠道暂不可用"));
        UserInfoInTokenBO info = new UserInfoInTokenBO();
        info.setUserId(7L);
        AuthUserContext.set(info);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        mvc.perform(get("/a/payment/groups/group-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("PAYMENT_CHANNEL_UNAVAILABLE"))
                .andExpect(jsonPath("$.msg").value("支付渠道暂不可用"))
                .andExpect(jsonPath("$.data.reason").value("PAYMENT_CHANNEL_UNAVAILABLE"));
    }

    @Test
    void paymentHttpJsonRejectsUnknownAttemptFieldsBeforeCallingTheProvider() throws Exception {
        CheckoutPaymentAttemptService service = mock(CheckoutPaymentAttemptService.class);
        CheckoutPaymentController controller = new CheckoutPaymentController();
        ReflectionTestUtils.setField(controller, "paymentService", service);
        UserInfoInTokenBO info = new UserInfoInTokenBO();
        info.setUserId(7L);
        AuthUserContext.set(info);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        mvc.perform(post("/a/payment/groups/group-1/attempts")
                        .header("Idempotency-Key", "abcdefghijklmnop")
                        .contentType("application/json")
                        .content("{\"channel\":\"ALIPAY\",\"totalFee\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.data[0]").value("totalFee:不支持此请求字段"));
        verifyNoInteractions(service);
    }
}
