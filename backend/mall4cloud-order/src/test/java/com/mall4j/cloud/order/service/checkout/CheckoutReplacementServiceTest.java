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
    @Mock private ReplacementRecoveryJournal recovery;
    @Mock private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Mock private CheckoutPaymentFeignClient paymentFeignClient;
    @Mock private UserAddrFeignClient userAddrFeignClient;
    @Mock private OrderService orderService;
    @Mock private OrderItemService orderItemService;
    @Mock private CheckoutQuoteFactory quoteFactory;
    @InjectMocks private CheckoutReplacementService service;

    @Test
    void cancellingOneChildClosesOldGroupAndLeavesRemainingOrdersForConfirmedRequote() {
        long deadline = Instant.now().plusSeconds(900).toEpochMilli();
        CheckoutPaymentGroupVO oldGroup = group("old", deadline);
        when(orderService.getOrderByOrderIdAndUserId(101L, 7L)).thenReturn(order(101L, 1, 300L));
        when(orderService.getOrderByOrderIdAndUserId(202L, 7L)).thenReturn(order(202L, 1, 700L));
        when(checkoutMapper.getPaymentGroupByOrder(101L, 7L)).thenReturn(oldGroup);
        var locked = group("old", oldGroup.getExpiresAtEpochMs()); locked.setStatus("FROZEN");
        when(checkoutMapper.lockPaymentGroup("old")).thenReturn(locked);
        when(checkoutMapper.lockPaymentGroupOrderIds("old")).thenReturn(List.of(101L, 202L));
        PaymentGroupFreezeVO freeze = freeze("UNPAID");
        when(paymentFeignClient.freezeGroup("old", 7L)).thenReturn(ServerResponseEntity.success(freeze));
        when(checkoutMapper.transitionPaymentGroup("old", 7L, "FROZEN", "REPLACED", null)).thenReturn(1);

        var result = service.cancelAndRecompose(7L, 101L);

        assertEquals("101", result.cancelledOrderId());
        assertEquals(List.of("202"), result.remainingOrderIds());
        assertNull(result.replacementPaymentGroupId());
        assertTrue(result.replacementQuoteRequired());
        verify(orderService).cancelOrderAndGetCancelOrderIds(List.of(101L));
        var cancellationOrder = inOrder(orderService, checkoutMapper);
        cancellationOrder.verify(orderService).cancelOrderAndGetCancelOrderIds(List.of(101L));
        cancellationOrder.verify(checkoutMapper).deactivatePaymentGroupOrders("old", List.of(101L));
        cancellationOrder.verify(orderService).notifyStockReleaseAfterCommit(List.of(101L));
        verify(checkoutMapper, never()).insertPaymentGroup(any());
        verify(checkoutMapper).deactivatePaymentGroupOrders("old", List.of(101L));
        verify(checkoutMapper).lockPaymentGroupOrderIds("old");
    }

    @Test
    void expiredGroupCancelsEveryChildAndDoesNotCreateAnotherPayableGroup() {
        CheckoutPaymentGroupVO oldGroup = group("old", Instant.now().minusSeconds(5).toEpochMilli());
        when(orderService.getOrderByOrderIdAndUserId(101L, 7L)).thenReturn(order(101L, 1, 300L));
        when(orderService.getOrderByOrderIdAndUserId(202L, 7L)).thenReturn(order(202L, 1, 700L));
        when(checkoutMapper.getPaymentGroupByOrder(101L, 7L)).thenReturn(oldGroup);
        var locked = group("old", oldGroup.getExpiresAtEpochMs()); locked.setStatus("FROZEN");
        when(checkoutMapper.lockPaymentGroup("old")).thenReturn(locked);
        when(checkoutMapper.lockPaymentGroupOrderIds("old")).thenReturn(List.of(101L, 202L));
        when(paymentFeignClient.freezeGroup("old", 7L)).thenReturn(ServerResponseEntity.success(freeze("UNPAID")));
        when(checkoutMapper.transitionPaymentGroup("old", 7L, "FROZEN", "EXPIRED", null)).thenReturn(1);

        var result = service.cancelAndRecompose(7L, 101L);

        assertEquals("EXPIRED", result.groupStatus());
        assertNull(result.replacementPaymentGroupId());
        verify(orderService).cancelOrderAndGetCancelOrderIds(List.of(101L, 202L));
        verify(orderService).notifyStockReleaseAfterCommit(List.of(101L, 202L));
        verify(checkoutMapper, never()).insertPaymentGroup(any());
    }

    @Test
    void versionedLegacyOrderRegistersOnlyAfterItsNestedGlobalHelperReturns() {
        Order target = order(101L, 1, 300L); target.setVersion(3L);
        when(orderService.getOrderByOrderIdAndUserId(101L, 7L)).thenReturn(target);

        var result = service.cancelAndRecompose(7L, 101L, 3L);

        assertEquals("CANCELLED", result.groupStatus());
        var cancellationOrder = inOrder(orderService);
        cancellationOrder.verify(orderService).cancelOrderAtVersion(101L, 7L, 3L);
        cancellationOrder.verify(orderService).notifyStockReleaseAfterCommit(List.of(101L));
    }

    @Test
    void abandonedAddressChangeResumesOnlyAfterVerifiedUnpaid() {
        var frozen = group("old", Instant.now().plusSeconds(900).toEpochMilli()); frozen.setStatus("FROZEN");
        when(checkoutMapper.getPaymentGroup("old")).thenReturn(frozen);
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
