package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.model.OrderShipment;
import org.junit.jupiter.api.Test;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

class MerchantShipmentTimelineServiceTest {
    @Test
    void mapsOnlyPersistedShipmentAsCreatedAndDisclosesCarrierTrackingGap() {
        OrderShipment shipment = new OrderShipment();
        shipment.setOrderId(9001L); shipment.setShopId(7L);
        shipment.setCarrierCode("TEST_CARRIER"); shipment.setCarrierName("TEST Carrier");
        shipment.setTrackingNumber("TEST-9001"); shipment.setMode("TEST");
        shipment.setCreatedAt(Date.from(java.time.Instant.parse("2026-12-31T12:34:56Z")));

        var result = MerchantShipmentTimelineService.build(shipment, null);

        assertEquals("CREATED", result.getStatus());
        assertEquals("TEST_CARRIER", result.getCarrierCode());
        var event = (com.mall4j.cloud.order.vo.app.ConsumerLogisticsVO.LogisticsEvent) result.getEvents().get(0);
        assertEquals("2026-12-31T12:34:56Z", event.time());
        assertEquals("CREATED", event.status());
        assertEquals("", event.location());
        assertTrue(result.getUnavailableReason().contains("承运商"));
    }

    @Test
    void addsOnlyAuthoritativeReceiptAfterShipmentAndOrdersNewestFirst() {
        OrderShipment shipment = new OrderShipment();
        shipment.setOrderId(9001L); shipment.setShopId(7L);
        shipment.setCarrierCode("TEST_CARRIER"); shipment.setCarrierName("TEST Carrier");
        shipment.setTrackingNumber("TEST-9001"); shipment.setMode("TEST");
        shipment.setCreatedAt(Date.from(java.time.Instant.parse("2026-12-31T12:34:56Z")));

        var result = MerchantShipmentTimelineService.build(shipment,
                Date.from(java.time.Instant.parse("2026-12-31T14:00:00Z")));

        assertEquals("DELIVERED", result.getStatus());
        assertEquals(2, result.getEvents().size());
        var delivered = (com.mall4j.cloud.order.vo.app.ConsumerLogisticsVO.LogisticsEvent) result.getEvents().get(0);
        var created = (com.mall4j.cloud.order.vo.app.ConsumerLogisticsVO.LogisticsEvent) result.getEvents().get(1);
        assertEquals("DELIVERED", delivered.status());
        assertEquals("买家确认收货/系统记录", delivered.description());
        assertEquals("2026-12-31T14:00:00Z", delivered.time());
        assertEquals("CREATED", created.status());
    }

    @Test
    void ignoresReceiptBeforeShipmentAndNeverCreatesAnEventWithoutShipment() {
        OrderShipment shipment = new OrderShipment();
        shipment.setOrderId(9001L); shipment.setShopId(7L);
        shipment.setCarrierCode("TEST_CARRIER"); shipment.setCarrierName("TEST Carrier");
        shipment.setTrackingNumber("TEST-9001"); shipment.setMode("TEST");
        shipment.setCreatedAt(Date.from(java.time.Instant.parse("2026-12-31T12:34:56Z")));

        var result = MerchantShipmentTimelineService.build(shipment,
                Date.from(java.time.Instant.parse("2026-12-31T10:00:00Z")));
        assertEquals("CREATED", result.getStatus());
        assertEquals(1, result.getEvents().size());
        assertUnavailable(MerchantShipmentTimelineService.build(null,
                Date.from(java.time.Instant.parse("2026-12-31T14:00:00Z"))));
    }

    @Test
    void missingOrIncompleteShipmentDoesNotInventEvents() {
        OrderShipment incomplete = new OrderShipment();
        incomplete.setOrderId(1L); incomplete.setShopId(7L); incomplete.setCreatedAt(new Date());
        assertUnavailable(MerchantShipmentTimelineService.build(incomplete, new Date()));
    }

    private void assertUnavailable(com.mall4j.cloud.order.vo.merchant.LogisticsVO logistics) {
        assertEquals("UNAVAILABLE", logistics.getStatus());
        assertTrue(logistics.getEvents().isEmpty());
        assertNotNull(logistics.getUnavailableReason());
    }
}
