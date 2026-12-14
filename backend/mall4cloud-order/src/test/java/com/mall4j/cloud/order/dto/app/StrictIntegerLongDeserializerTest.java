package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StrictIntegerLongDeserializerTest {
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void acceptsIntegralJsonNumber() throws Exception {
        CheckoutQuoteRequest request = objectMapper.readValue("{\"points\":12}", CheckoutQuoteRequest.class);
        assertEquals(12L, request.getPoints());
    }

    @Test
    void rejectsFractionalAndStringValuesInsteadOfTruncatingOrCoercing() {
        assertThrows(Exception.class, () -> objectMapper.readValue("{\"points\":1.5}", CheckoutQuoteRequest.class));
        assertThrows(Exception.class, () -> objectMapper.readValue("{\"points\":\"12\"}", CheckoutQuoteRequest.class));
    }

    @Test
    void rejectsValuesOutsideLongRange() {
        assertThrows(Exception.class, () -> objectMapper.readValue("{\"points\":9223372036854775808}", CheckoutQuoteRequest.class));
    }
}
