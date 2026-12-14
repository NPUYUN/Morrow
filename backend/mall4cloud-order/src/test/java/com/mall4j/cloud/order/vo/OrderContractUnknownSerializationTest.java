package com.mall4j.cloud.order.vo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.mall4j.cloud.order.vo.app.AftersaleEligibilityVO;
import com.mall4j.cloud.order.vo.app.ConsumerLogisticsVO;
import com.mall4j.cloud.order.vo.merchant.LogisticsVO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderContractUnknownSerializationTest {
    private final ObjectMapper mapper = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_EMPTY);

    @Test
    void keepsUnknownPaymentAndRefundFactsAsExplicitNullsAndExposesTheirReason() {
        OrderShopVO order = new OrderShopVO();
        order.setActualTotal(null);
        order.setActualTotalUnavailableReason("订单尚未支付");
        OrderItemVO item = new OrderItemVO();
        item.setPaidGoodsFee(null);
        item.setRefundedFee(null);
        item.setRefundedQuantity(null);
        item.setRefundableFee(null);
        item.setRefundableQuantity(null);
        item.setAfterSaleUnavailableReason("缺少权威成交或退款台账");
        order.setOrderItems(List.of(item));

        JsonNode json = mapper.valueToTree(order);

        assertTrue(json.has("actualTotal"));
        assertTrue(json.get("actualTotal").isNull());
        assertEquals("订单尚未支付", json.get("actualTotalUnavailableReason").asText());
        JsonNode jsonItem = json.get("orderItems").get(0);
        for (String field : List.of("paidGoodsFee", "refundedFee", "refundedQuantity", "refundableFee", "refundableQuantity")) {
            assertTrue(jsonItem.has(field), field + " should be represented as unknown");
            assertTrue(jsonItem.get(field).isNull(), field + " must not be imputed");
        }
        assertEquals("缺少权威成交或退款台账", jsonItem.get("afterSaleUnavailableReason").asText());
    }

    @Test
    void keepsNoShipmentMetadataNullAndDoesNotInventEventsOrDeadline() {
        ConsumerLogisticsVO logistics = new ConsumerLogisticsVO();
        logistics.setStatus("UNAVAILABLE");
        logistics.setEvents(List.of());
        logistics.setUpdatedAt(null);
        logistics.setUnavailableReason("该订单尚无已保存的发货记录");
        LogisticsVO merchantLogistics = new LogisticsVO();
        merchantLogistics.setStatus("UNAVAILABLE");
        merchantLogistics.setEvents(List.of());
        merchantLogistics.setUpdatedAt(null);
        merchantLogistics.setUnavailableReason("尚无物流发货记录");
        AftersaleEligibilityVO eligibility = new AftersaleEligibilityVO();
        eligibility.setDeadline(null);

        JsonNode logisticsJson = mapper.valueToTree(logistics);
        JsonNode merchantLogisticsJson = mapper.valueToTree(merchantLogistics);
        JsonNode eligibilityJson = mapper.valueToTree(eligibility);

        for (String field : List.of("carrierCode", "carrierName", "trackingNumber", "mode", "updatedAt")) {
            assertTrue(logisticsJson.has(field));
            assertTrue(logisticsJson.get(field).isNull(), field + " must remain unknown without a shipment");
            assertTrue(merchantLogisticsJson.has(field));
            assertTrue(merchantLogisticsJson.get(field).isNull(), field + " must remain unknown for merchant details too");
        }
        assertTrue(logisticsJson.get("events").isArray());
        assertEquals(0, logisticsJson.get("events").size());
        assertTrue(merchantLogisticsJson.get("events").isArray());
        assertEquals(0, merchantLogisticsJson.get("events").size());
        assertTrue(eligibilityJson.has("deadline"));
        assertTrue(eligibilityJson.get("deadline").isNull());
    }
}
