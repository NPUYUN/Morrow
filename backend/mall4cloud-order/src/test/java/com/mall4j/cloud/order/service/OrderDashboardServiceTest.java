package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.mapper.OrderMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderDashboardServiceTest {
    @Mock private OrderMapper orderMapper;
    @InjectMocks private OrderDashboardService service;

    @Test
    void countsPendingShipmentOnlyForRequestedShop() {
        when(orderMapper.countDashboardPendingShipmentByShopId(301L)).thenReturn(7L);

        assertEquals(7, service.countPendingShipment(301L));

        verify(orderMapper).countDashboardPendingShipmentByShopId(301L);
    }

    @Test
    void rejectsMissingOrNonPositiveShopScope() {
        assertThrows(IllegalArgumentException.class, () -> service.countPendingShipment(null));
        assertThrows(IllegalArgumentException.class, () -> service.countPendingShipment(0L));
        verifyNoInteractions(orderMapper);
    }
}
