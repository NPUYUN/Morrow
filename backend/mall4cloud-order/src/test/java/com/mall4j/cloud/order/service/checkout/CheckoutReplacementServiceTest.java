package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.api.order.feign.CheckoutPaymentFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.api.order.vo.PaymentGroupFreezeVO;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.service.OrderItemService;
import com.mall4j.cloud.order.service.OrderService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutReplacementServiceTest {
    @Mock private CheckoutMapper checkoutMapper;
    @Mock private CheckoutPaymentFeignClient paymentFeignClient;
    @Mock private UserAddrFeignClient userAddrFeignClient;
    @Mock private OrderService orderService;
    @Mock private OrderItemService orderItemService;
    @Mock private CheckoutQuoteFactory quoteFactory;
    @InjectMocks private CheckoutReplacementService service;

    @Test
    void cancellingOneChildClosesOldAttemptAndRecomposesRemainingOrders() {
        long deadline = Instant.now().plusSeconds(900).toEpochMilli();
        CheckoutPaymentGroupVO oldGroup = group("old", deadline);
        when(orderService.getOrderByOrderIdAndUserId(101L, 7L)).thenReturn(order(101L, 1, 300L));
        when(orderService.getOrderByOrderIdAndUserId(202L, 7L)).thenReturn(order(202L, 1, 700L));
        when(checkoutMapper.getPaymentGroupByOrder(101L, 7L)).thenReturn(oldGroup);
        when(checkoutMapper.getPaymentGroupOrderIds("old")).thenReturn(List.of(101L, 202L));
        PaymentGroupFreezeVO freeze = freeze("UNPAID");
        when(paymentFeignClient.freezeGroup("old", 7L)).thenReturn(ServerResponseEntity.success(freeze));
        when(checkoutMapper.transitionPaymentGroup("old", 7L, "FROZEN", "REPLACED", null)).thenReturn(1);

        var result = service.cancelAndRecompose(7L, 101L);

        assertEquals("101", result.cancelledOrderId());
        assertEquals(List.of("202"), result.remainingOrderIds());
        assertNotNull(result.replacementPaymentGroupId());
        verify(orderService).cancelOrderAndGetCancelOrderIds(List.of(101L));
        ArgumentCaptor<CheckoutPaymentGroupVO> groupCaptor = ArgumentCaptor.forClass(CheckoutPaymentGroupVO.class);
        verify(checkoutMapper).insertPaymentGroup(groupCaptor.capture());
        assertEquals(700L, groupCaptor.getValue().getPayableFee());
        assertEquals(deadline, groupCaptor.getValue().getExpiresAtEpochMs());
        verify(checkoutMapper).deactivatePaymentGroupOrders("old", List.of(101L, 202L));
    }

    @Test
    void expiredGroupCancelsEveryChildAndDoesNotCreateAnotherPayableGroup() {
        CheckoutPaymentGroupVO oldGroup = group("old", Instant.now().minusSeconds(5).toEpochMilli());
        when(orderService.getOrderByOrderIdAndUserId(101L, 7L)).thenReturn(order(101L, 1, 300L));
        when(orderService.getOrderByOrderIdAndUserId(202L, 7L)).thenReturn(order(202L, 1, 700L));
        when(checkoutMapper.getPaymentGroupByOrder(101L, 7L)).thenReturn(oldGroup);
        when(checkoutMapper.getPaymentGroupOrderIds("old")).thenReturn(List.of(101L, 202L));
        when(paymentFeignClient.freezeGroup("old", 7L)).thenReturn(ServerResponseEntity.success(freeze("UNPAID")));
        when(checkoutMapper.transitionPaymentGroup("old", 7L, "FROZEN", "EXPIRED", null)).thenReturn(1);

        var result = service.cancelAndRecompose(7L, 101L);

        assertEquals("EXPIRED", result.groupStatus());
        assertNull(result.replacementPaymentGroupId());
        verify(orderService).cancelOrderAndGetCancelOrderIds(List.of(101L, 202L));
        verify(checkoutMapper, never()).insertPaymentGroup(any());
    }

    @Test
    void abandonedAddressChangeResumesOnlyAfterVerifiedUnpaid() {
        when(checkoutMapper.getPaymentGroup("old")).thenReturn(group("old", Instant.now().plusSeconds(900).toEpochMilli()));
        when(paymentFeignClient.resumeGroup("old", 7L)).thenReturn(ServerResponseEntity.success(freeze("UNPAID")));

        PaymentGroupFreezeVO result = service.resumeReplacement(7L, "old");

        assertEquals("UNPAID", result.getResult());
        verify(paymentFeignClient).resumeGroup("old", 7L);
    }

    private CheckoutPaymentGroupVO group(String id, long expiresAt) {
        CheckoutPaymentGroupVO group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId(id);
        group.setUserId(7L);
        group.setPayableFee(1000L);
        group.setExpiresAtEpochMs(expiresAt);
        group.setStatus("OPEN");
        return group;
    }

    private PaymentGroupFreezeVO freeze(String result) {
        PaymentGroupFreezeVO freeze = new PaymentGroupFreezeVO();
        freeze.setPaymentGroupId("old");
        freeze.setResult(result);
        return freeze;
    }

    private Order order(long orderId, int status, long total) {
        Order order = new Order();
        order.setOrderId(orderId);
        order.setStatus(status);
        order.setIsPayed(0);
        order.setTotal(total);
        return order;
    }
}
