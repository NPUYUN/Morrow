package com.mall4j.cloud.common.handler;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.response.v1.V1ErrorCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RequestValidationFieldTest {
    @Test
    void reportsJacksonFieldPathWithoutEchoingRejectedValues() {
        ObjectMapper mapper = new ObjectMapper();
        String json = "{\"items\":[{\"version\":\"private-request-value\"}]}";
        JsonMappingException cause = assertThrows(JsonMappingException.class,
                () -> mapper.readValue(json, Input.class));
        var error = new HttpMessageNotReadableException("unreadable", cause,
                new MockHttpInputMessage(json.getBytes(StandardCharsets.UTF_8)));
        var response = new DefaultExceptionHandlerConfig(new V1ErrorCatalog(mapper)).unreadableRequestHandler(error);
        assertEquals(List.of("items[0].version:请求字段格式不正确"), response.getBody().getData());
        assertFalse(response.getBody().getData().toString().contains("private-request-value"));
    }

    private record Input(List<Item> items) { }
    private record Item(Long version) { }
}
