package com.mall4j.cloud.payment.service.checkout;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.mall4j.cloud.api.order.vo.AftersaleRefundVO;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AftersaleRefundSerializationTest {
    @Test
    void publicRefundKeepsRequiredNullAndEmptyFieldsUnderTheGlobalNonEmptyPolicy() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        mapper.setSerializationInclusion(JsonInclude.Include.NON_EMPTY);
        AftersaleRefundVO refund = new AftersaleRefundVO("9301", "9201", "9001", 125L, "CNY",
                "ALIPAY", "PROCESSING", 0L, 0L, List.of(),
                Instant.parse("2026-12-02T02:00:00Z"), null, null, 1L);

        var json = mapper.readTree(mapper.writeValueAsString(refund));

        assertEquals(14, json.size());
        assertTrue(json.has("completedAt"));
        assertTrue(json.get("completedAt").isNull());
        assertTrue(json.has("failureReason"));
        assertTrue(json.get("failureReason").isNull());
        assertTrue(json.has("returnedCouponIds"));
        assertTrue(json.get("returnedCouponIds").isArray());
        assertEquals(0, json.get("returnedCouponIds").size());
        assertEquals(0, json.get("refundedPoints").longValue());
        assertFalse(json.has("mode"));
    }
}
