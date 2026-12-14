package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.order.vo.app.CheckoutSubmitVO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CheckoutTradeOrderStructureTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void tradeCreatedUsesPerShopOrdersWhilePaymentGroupUsesOrderIds() throws Exception {
        CheckoutSubmitVO created = new CheckoutSubmitVO("trade-1", "group-1",
                List.of(new CheckoutSubmitVO.ShopOrder("101", "301", 400L),
                        new CheckoutSubmitVO.ShopOrder("202", "302", 600L)),
                1000L, null, "PENDING");
        JsonNode createdJson = mapper.readTree(mapper.writeValueAsString(created));

        assertTrue(createdJson.get("orders").isArray());
        assertEquals("101", createdJson.get("orders").get(0).get("orderId").asText());
        assertEquals("301", createdJson.get("orders").get(0).get("shopId").asText());
        assertEquals(400L, createdJson.get("orders").get(0).get("payableFee").asLong());
        assertFalse(createdJson.has("orderIds"));

        CheckoutPaymentGroupVO group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId("group-1");
        group.setOrderIds(List.of(101L, 202L));
        JsonNode groupJson = mapper.readTree(mapper.writeValueAsString(group));

        assertTrue(groupJson.get("orderIds").isArray());
        assertEquals(2, groupJson.get("orderIds").size());
        assertFalse(groupJson.has("orders"));
    }
}
