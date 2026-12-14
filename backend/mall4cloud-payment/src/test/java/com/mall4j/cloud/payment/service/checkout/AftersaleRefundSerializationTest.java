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

        assertEquals(15, json.size());
        assertEquals("NOT_REQUIRED",json.get("marketingCompensationStatus").asText());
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

    @Test
    void pendingRightsRemainExplicitlyNullUnderGlobalNonEmptySerialization() throws Exception {
        ObjectMapper mapper=new ObjectMapper().registerModule(new JavaTimeModule());
        mapper.setSerializationInclusion(JsonInclude.Include.NON_EMPTY);
        var refund=new AftersaleRefundVO("9301","9201","9001",125L,"CNY","ALIPAY","SUCCEEDED",null,null,null,
                Instant.parse("2026-12-09T02:00:00Z"),null,null,2L,"UNKNOWN");
        var body=mapper.readTree(mapper.writeValueAsString(refund));
        assertEquals("SUCCEEDED",body.path("status").asText());assertEquals("UNKNOWN",body.path("marketingCompensationStatus").asText());
        for(String field:List.of("refundedPoints","reversedRewardPoints","returnedCouponIds")){
            assertTrue(body.has(field));assertTrue(body.get(field).isNull());
        }
    }
}
