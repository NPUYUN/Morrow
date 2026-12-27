package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.service.impl.OrderServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConsumerOrderRecordDeletionTest {
    private static final long ORDER_ID = 33L;
    private static final long USER_ID = 51L;

    @Mock private OrderMapper orders;
    @Mock private AftersaleMapper aftersales;
    @InjectMocks private OrderServiceImpl service;

    @Test
    void completedOrderCanBeHiddenAndRetriedWithoutBumpingVersionTwice() {
        Order row = arrangeLockedOrder(OrderStatus.SUCCESS, 0);
        when(orders.deleteOrder(ORDER_ID, USER_ID)).thenAnswer(call -> {
            row.setDeleteStatus(2);
            row.setVersion(5L);
            return 1;
        });

        service.deleteOrder(ORDER_ID, USER_ID, 4L);
        service.deleteOrder(ORDER_ID, USER_ID, 4L);

        verify(orders).deleteOrder(ORDER_ID, USER_ID);
        assertEquals(OrderStatus.SUCCESS.value(), row.getStatus());
    }

    @Test
    void aConsumerCannotTouchAnotherOwnersOrderGuard() {
        assertThrows(Mall4cloudException.class, () -> service.deleteOrder(ORDER_ID, USER_ID + 1, 4L));
        verifyNoInteractions(aftersales);
        verify(orders, never()).deleteOrder(anyLong(), anyLong());
    }

    @Test
    void movingOrderOrStaleVersionCannotBeHidden() {
        Order row = arrangeLockedOrder(OrderStatus.CONSIGNMENT, 0);
        assertThrows(Mall4cloudException.class, () -> service.deleteOrder(ORDER_ID, USER_ID, 4L));
        row.setStatus(OrderStatus.CLOSE.value());
        assertEquals("VERSION_CONFLICT", assertThrows(ApiV1Exception.class,
                () -> service.deleteOrder(ORDER_ID, USER_ID, 3L)).getCode());
        verify(orders, never()).deleteOrder(anyLong(), anyLong());
    }

    @Test
    void inFlightAftersaleKeepsCompletedOrderVisible() {
        arrangeLockedOrder(OrderStatus.SUCCESS, 0);
        when(aftersales.hasBlockingAftersale(ORDER_ID)).thenReturn(true);

        assertEquals("ORDER_STATE_CONFLICT", assertThrows(ApiV1Exception.class,
                () -> service.deleteOrder(ORDER_ID, USER_ID, 4L)).getCode());
        verify(orders, never()).deleteOrder(anyLong(), anyLong());
    }

    private Order arrangeLockedOrder(OrderStatus status, int deleteStatus) {
        Order row = new Order();
        row.setOrderId(ORDER_ID);
        row.setUserId(USER_ID);
        row.setStatus(status.value());
        row.setVersion(4L);
        row.setDeleteStatus(deleteStatus);
        when(orders.getOrderByOrderIdAndUserId(ORDER_ID, USER_ID)).thenReturn(row);
        when(aftersales.lockFulfillmentGuard(ORDER_ID)).thenReturn(ORDER_ID);
        when(orders.lockOwnedOrderRecord(ORDER_ID, USER_ID)).thenReturn(row);
        return row;
    }
}
