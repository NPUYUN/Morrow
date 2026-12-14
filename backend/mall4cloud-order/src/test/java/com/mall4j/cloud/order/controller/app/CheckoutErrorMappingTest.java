package com.mall4j.cloud.order.controller.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.common.handler.ApiContractResponseAdvice;
import com.mall4j.cloud.common.response.v1.V1ErrorCatalog;
import com.mall4j.cloud.order.service.checkout.CheckoutException;
import com.mall4j.cloud.order.service.checkout.CheckoutService;
import com.mall4j.cloud.order.vo.app.CheckoutErrorData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CheckoutErrorMappingTest {
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void explicitBusinessReasonIsTheTopLevelApiCodeAndRetainsLocationData() throws Exception {
        CheckoutController controller = new CheckoutController();
        CheckoutException error = new CheckoutException("OUT_OF_STOCK", "库存不足",
                new CheckoutErrorData("OUT_OF_STOCK", "sku-1", 3, 2, null, Map.of("spuId", "spu-1")));

        JsonNode response = objectMapper.valueToTree(controller.checkoutError(error));

        assertEquals("OUT_OF_STOCK", response.path("code").asText());
        assertEquals("库存不足", response.path("msg").asText());
        assertEquals("OUT_OF_STOCK", response.path("data").path("reason").asText());
        assertEquals("sku-1", response.path("data").path("skuId").asText());
    }

    @AfterEach
    void clearAuthContext() { AuthUserContext.clean(); }

    @Test
    void checkoutHttpJsonExposesOutOfStockAsTheTopLevelCode() throws Exception {
        CheckoutService service = mock(CheckoutService.class);
        CheckoutController controller = new CheckoutController();
        ReflectionTestUtils.setField(controller, "checkoutService", service);
        ReflectionTestUtils.setField(controller, "replacementService", mock(com.mall4j.cloud.order.service.checkout.CheckoutReplacementService.class));
        when(service.quote(eq(7L), any())).thenThrow(new CheckoutException("OUT_OF_STOCK", "库存不足",
                new CheckoutErrorData("OUT_OF_STOCK", "1001", 3, 2, null, Map.of("spuId", "101"))));
        setUserContext();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        mvc.perform(post("/a/checkout/quote").contentType("application/json")
                        .content("{\"cartItemIds\":[\"301\"],\"addressId\":\"501\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OUT_OF_STOCK"))
                .andExpect(jsonPath("$.msg").value("库存不足"))
                .andExpect(jsonPath("$.data.reason").value("OUT_OF_STOCK"))
                .andExpect(jsonPath("$.data.skuId").value("1001"));
    }

    @Test
    void checkoutHttpJsonRejectsUnknownQuoteFieldsBeforePricing() throws Exception {
        CheckoutService service = mock(CheckoutService.class);
        CheckoutController controller = new CheckoutController();
        ReflectionTestUtils.setField(controller, "checkoutService", service);
        ReflectionTestUtils.setField(controller, "replacementService", mock(com.mall4j.cloud.order.service.checkout.CheckoutReplacementService.class));
        setUserContext();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        mvc.perform(post("/a/checkout/quote").contentType("application/json")
                        .content("{\"cartItemIds\":[\"301\"],\"addressId\":\"501\",\"ignoredTotal\":12345}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.data[0]").value("ignoredTotal:不支持此请求字段"));
        verifyNoInteractions(service);
    }

    @Test
    void buyNowWrongCountTypeReturnsV1FieldErrorWithHttp422() throws Exception {
        CheckoutService service = mock(CheckoutService.class);
        CheckoutController controller = new CheckoutController();
        ReflectionTestUtils.setField(controller, "checkoutService", service);
        ReflectionTestUtils.setField(controller, "replacementService", mock(com.mall4j.cloud.order.service.checkout.CheckoutReplacementService.class));
        setUserContext();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ApiContractResponseAdvice(objectMapper, new V1ErrorCatalog(objectMapper)))
                .build();

        mvc.perform(post("/a/checkout/buy-now/quote").contentType("application/json")
                        .content("{\"skuId\":\"1001\",\"count\":\"1\",\"addressId\":\"9\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.operationState").value("REJECTED"))
                .andExpect(jsonPath("$.details.fieldErrors[0].field").value("count"));
        mvc.perform(post("/a/checkout/buy-now/quote").contentType("application/json")
                        .content("{\"skuId\":1001,\"count\":1,\"addressId\":\"9\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fieldErrors[0].field").value("skuId"));
        verifyNoInteractions(service);
    }

    private void setUserContext() {
        UserInfoInTokenBO info = new UserInfoInTokenBO();
        info.setUserId(7L);
        AuthUserContext.set(info);
    }

    @Test
    void missingFreightRuleIsAVisibleDefiniteRejectionRatherThanUnknownServerFailure() throws Exception {
        var rules = mock(com.mall4j.cloud.api.multishop.feign.FreightRuleFeignClient.class);
        when(rules.rule(81L)).thenReturn(com.mall4j.cloud.common.response.ServerResponseEntity.success(Map.of("configured", false)));
        var freight = new com.mall4j.cloud.order.service.checkout.FreightPricingService(rules);
        CheckoutService service = mock(CheckoutService.class);
        when(service.buyNowQuote(eq(7L), any())).thenAnswer(call -> { freight.require(81L, 61L, 1000L); throw new AssertionError("missing rule cannot produce a quote"); });
        CheckoutController controller = new CheckoutController();
        ReflectionTestUtils.setField(controller, "checkoutService", service); setUserContext();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new ApiContractResponseAdvice(objectMapper, new V1ErrorCatalog(objectMapper))).build();
        mvc.perform(post("/a/checkout/buy-now/quote").contentType("application/json")
            .content("{\"skuId\":\"1001\",\"count\":1,\"addressId\":\"9\"}"))
            .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.details.operationState").value("REJECTED"))
            .andExpect(jsonPath("$.details.fieldErrors[0].field").value("freightRule"))
            .andExpect(jsonPath("$.details.fieldErrors[0].message").value("店铺尚未配置运费，请联系商家完成配送设置"));
        verify(rules).rule(81L);
    }

    @Test
    void freightRpcOutageKeepsItsServiceUnavailableSemantics() throws Exception {
        var rules = mock(com.mall4j.cloud.api.multishop.feign.FreightRuleFeignClient.class);
        when(rules.rule(81L)).thenThrow(new IllegalStateException("transport unavailable"));
        var freight = new com.mall4j.cloud.order.service.checkout.FreightPricingService(rules);
        CheckoutService service = mock(CheckoutService.class);
        when(service.buyNowQuote(eq(7L), any())).thenAnswer(call -> { freight.require(81L, 61L, 1000L); throw new AssertionError("outage cannot produce a quote"); });
        CheckoutController controller = new CheckoutController();
        ReflectionTestUtils.setField(controller, "checkoutService", service); setUserContext();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new ApiContractResponseAdvice(objectMapper, new V1ErrorCatalog(objectMapper))).build();
        mvc.perform(post("/a/checkout/buy-now/quote").contentType("application/json")
            .content("{\"skuId\":\"1001\",\"count\":1,\"addressId\":\"9\"}"))
            .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
            .andExpect(jsonPath("$.details.operationState").value("UNKNOWN"));
    }
}
