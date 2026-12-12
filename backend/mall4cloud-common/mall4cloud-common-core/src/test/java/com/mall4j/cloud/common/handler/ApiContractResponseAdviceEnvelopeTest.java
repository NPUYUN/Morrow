package com.mall4j.cloud.common.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.response.v1.ApiError;
import com.mall4j.cloud.common.response.v1.ApiSuccess;
import com.mall4j.cloud.common.response.v1.V1ErrorCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class ApiContractResponseAdviceEnvelopeTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ApiContractResponseAdvice advice = new ApiContractResponseAdvice(mapper, new V1ErrorCatalog(mapper));

    @Test
    void wrapsSuccessAndOnlySerializesIdPropertiesAsStrings() throws Exception {
        MockHttpServletResponse servletResponse = new MockHttpServletResponse();
        Object body = advice.beforeBodyWrite(ServerResponseEntity.success(new Sample(Long.MAX_VALUE, 12345L, 2)),
                new MethodParameter(getClass().getDeclaredMethod("dummy"), -1), MediaType.APPLICATION_JSON,
                MappingJackson2HttpMessageConverter.class, request("/mall4cloud_order/p/myOrder/order_detail"),
                new ServletServerHttpResponse(servletResponse));

        ApiSuccess<?> success = assertInstanceOf(ApiSuccess.class, body);
        Map<?, ?> data = mapper.convertValue(success.data(), Map.class);
        assertEquals(Long.toString(Long.MAX_VALUE), data.get("orderId"));
        assertEquals(12345L, ((Number) data.get("actualTotal")).longValue());
        assertEquals(200, servletResponse.getStatus());
    }

    @Test
    void mapsLegacyBusinessErrorsToV1StatusAndDetails() throws Exception {
        MockHttpServletResponse servletResponse = new MockHttpServletResponse();
        Object body = advice.beforeBodyWrite(ServerResponseEntity.fail(ResponseEnum.NOT_STOCK, List.of("skuId:库存不足")),
                new MethodParameter(getClass().getDeclaredMethod("dummy"), -1), MediaType.APPLICATION_JSON,
                MappingJackson2HttpMessageConverter.class, request("/mall4cloud_product/a/shop_cart/change_item"),
                new ServletServerHttpResponse(servletResponse));

        ApiError error = assertInstanceOf(ApiError.class, body);
        assertEquals("OUT_OF_STOCK", error.code());
        assertEquals(409, servletResponse.getStatus());
        assertEquals("REJECTED", error.details().operationState());
        assertEquals("skuId", error.details().fieldErrors().get(0).field());

        MockHttpServletResponse stockResponse = new MockHttpServletResponse();
        ApiError stockError = (ApiError) advice.beforeBodyWrite(ServerResponseEntity.fail(ResponseEnum.NOT_STOCK, List.of(9001L, 9002L)),
                new MethodParameter(getClass().getDeclaredMethod("dummy"), -1), MediaType.APPLICATION_JSON,
                MappingJackson2HttpMessageConverter.class, request("/mall4cloud_product/a/shop_cart/change_item"),
                new ServletServerHttpResponse(stockResponse));
        assertEquals(List.of("9001", "9002"), stockError.details().relatedIds());
    }

    @Test
    void exposesRequestValidationAs422WithNamedFieldsWithoutChangingFeignErrors() throws Exception {
        for (ResponseEnum legacyCode : List.of(ResponseEnum.METHOD_ARGUMENT_NOT_VALID, ResponseEnum.HTTP_MESSAGE_NOT_READABLE)) {
            ServerResponseEntity<List<String>> legacy = ServerResponseEntity.fail(legacyCode, List.of("skus[0].priceFee:请求字段格式不正确"));
            MockHttpServletResponse response = new MockHttpServletResponse();
            ApiError error = (ApiError) advice.beforeBodyWrite(legacy,
                    new MethodParameter(getClass().getDeclaredMethod("dummy"), -1), MediaType.APPLICATION_JSON,
                    MappingJackson2HttpMessageConverter.class, request("/mall4cloud_product/admin/spu"),
                    new ServletServerHttpResponse(response));
            assertEquals(422, response.getStatus());
            assertEquals("VALIDATION_FAILED", error.code());
            assertEquals("skus[0].priceFee", error.details().fieldErrors().get(0).field());
            Object internal = advice.beforeBodyWrite(legacy,
                    new MethodParameter(getClass().getDeclaredMethod("dummy"), -1), MediaType.APPLICATION_JSON,
                    MappingJackson2HttpMessageConverter.class, request("/mall4cloud_product/feign/spu"),
                    new ServletServerHttpResponse(new MockHttpServletResponse()));
            org.junit.jupiter.api.Assertions.assertSame(legacy, internal);
        }
    }

    @Test
    void leavesInternalFeignJavaResponsesUntouched() throws Exception {
        ServerResponseEntity<String> legacy = ServerResponseEntity.success("internal");
        Object body = advice.beforeBodyWrite(legacy, new MethodParameter(getClass().getDeclaredMethod("dummy"), -1),
                MediaType.APPLICATION_JSON, MappingJackson2HttpMessageConverter.class,
                request("/mall4cloud_order/feign/order/list"), new ServletServerHttpResponse(new MockHttpServletResponse()));
        org.junit.jupiter.api.Assertions.assertSame(legacy, body);
    }

    private static ServletServerHttpRequest request(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.addHeader("X-Request-Id", "REQ_test_1");
        return new ServletServerHttpRequest(request);
    }

    private void dummy() { }
    private record Sample(Long orderId, Long actualTotal, Integer count) { }
}
