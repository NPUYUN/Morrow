package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.order.mapper.OrderShippingMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderShipment;
import com.mall4j.cloud.order.vo.app.ConsumerLogisticsVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConsumerLogisticsServiceTest {
    private static final long ORDER_ID = 900L;
    private static final long SHOP_ID = 200L;

    @Mock private ConsumerOrderQueryService orderQueryService;
    @Mock private OrderShippingMapper shippingMapper;
    private ConsumerLogisticsService service;
    private UserInfoInTokenBO identity;
    private Order order;

    @BeforeEach
    void setUp() {
        service = new ConsumerLogisticsService(orderQueryService, shippingMapper);
        identity = new UserInfoInTokenBO(); identity.setUserId(7L); identity.setSysType(0);
        order = new Order(); order.setOrderId(ORDER_ID); order.setShopId(SHOP_ID); order.setUserId(7L);
        when(orderQueryService.getOwnedOrder(identity, "900")).thenReturn(order);
    }

    @Test
    void missingShipmentIsExplicitlyUnavailableAndDoesNotInventEvents() {
        when(shippingMapper.getShipment(ORDER_ID, SHOP_ID)).thenReturn(null);

        ConsumerLogisticsVO result = service.logistics(identity, "900");

        assertEquals("UNAVAILABLE", result.getStatus());
        assertTrue(result.getEvents().isEmpty());
        assertNull(result.getCarrierCode());
        assertNull(result.getTrackingNumber());
        assertNotNull(result.getUnavailableReason());
        verify(shippingMapper).getShipment(ORDER_ID, SHOP_ID);
    }

    @Test
    void corruptShipmentWithoutModeIsUnavailableRatherThanThrowingNullPointer() {
        OrderShipment shipment = new OrderShipment();
        shipment.setOrderId(ORDER_ID); shipment.setShopId(SHOP_ID);
        when(shippingMapper.getShipment(ORDER_ID, SHOP_ID)).thenReturn(shipment);

        ConsumerLogisticsVO result = service.logistics(identity, "900");

        assertEquals("UNAVAILABLE", result.getStatus());
        assertTrue(result.getEvents().isEmpty());
        assertNull(result.getMode());
    }

    @Test
    void shipmentReturnsOnlyItsSavedCarrierTrackingAndModeWithoutMockTrajectory() {
        Date created = Date.from(Instant.parse("2026-11-30T01:00:00Z"));
        OrderShipment shipment = new OrderShipment(); shipment.setOrderId(ORDER_ID); shipment.setShopId(SHOP_ID);
        shipment.setCarrierCode("TEST_CARRIER"); shipment.setCarrierName("测试承运商");
        shipment.setTrackingNumber("TEST202611300001"); shipment.setMode("TEST"); shipment.setCreatedAt(created);
        when(shippingMapper.getShipment(ORDER_ID, SHOP_ID)).thenReturn(shipment);

        ConsumerLogisticsVO result = service.logistics(identity, "900");

        assertEquals("TEST_CARRIER", result.getCarrierCode());
        assertEquals("TEST202611300001", result.getTrackingNumber());
        assertEquals("TEST", result.getMode());
        assertEquals("CREATED", result.getStatus());
        assertEquals("2026-11-30T01:00:00Z", result.getUpdatedAt());
        assertTrue(result.getEvents().isEmpty());
        assertTrue(result.getUnavailableReason().contains("轨迹接口尚未接入"));
        verify(shippingMapper).getShipment(ORDER_ID, SHOP_ID);
        verifyNoMoreInteractions(shippingMapper);
    }
}
