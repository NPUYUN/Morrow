package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.api.vo.search.EsOrderVO;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.vo.OrderItemVO;
import com.mall4j.cloud.order.vo.OrderShopVO;
import com.mall4j.cloud.order.vo.app.ConsumerOrderSummaryVO;
import com.mall4j.cloud.order.vo.merchant.MerchantOrderSummaryVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderTransactionProjectionServiceTest {
    @Mock private CheckoutMapper checkoutMapper;
    @Mock private OrderMapper orderMapper;
    @InjectMocks private OrderTransactionProjectionService service;

    @Test
    void listAndDetailUseTheSameVerifiedChildAllocationAndDoNotAdvertiseMissingAfterSales() {
        Order order = order(101L, 3, 1, 1000L);
        CheckoutPaymentGroupVO group = group("PAID", 475L);
        when(checkoutMapper.getPaymentGroupByOrder(101L, 7L)).thenReturn(group);
        when(orderMapper.getOrderByOrderIdAndUserId(101L, 7L)).thenReturn(order);

        OrderShopVO detail = new OrderShopVO();
        OrderItemVO detailItem = new OrderItemVO();
        detail.setOrderItems(List.of(detailItem));
        service.enrich(detail, order, 7L);

        EsOrderVO listRow = new EsOrderVO();
        listRow.setOrderId(101L);
        listRow.setActualTotal(1000L); // stale ES value must be overwritten
        service.enrich(listRow, 7L);

        assertEquals(475L, detail.getActualTotal());
        assertEquals(3L, detail.getVersion());
        assertEquals(475L, listRow.getActualTotal());
        assertEquals(3L, listRow.getVersion());
        assertEquals("paid-group", detail.getPaymentGroupId());
        assertEquals(detail.getPaymentGroupId(), listRow.getPaymentGroupId());
        assertEquals(detail.getAvailableActions(), listRow.getAvailableActions());
        assertEquals(List.of("CONFIRM_RECEIPT", "VIEW_LOGISTICS"), detail.getAvailableActions());
        assertFalse(detail.getAfterSaleEligible());
        assertNull(detail.getRefundableFee());
        assertNull(detail.getRefundableQuantity());
        assertNotNull(detail.getAfterSaleUnavailableReason());
        assertFalse(detailItem.getAfterSaleEligible());
        assertNull(detailItem.getRefundableFee());
    }

    @Test
    void missingAllocationDoesNotFallBackToOrderTotalOrExposeARefundAmount() {
        Order order = order(202L, 2, 1, 800L);
        when(checkoutMapper.getPaymentGroupByOrder(202L, 7L)).thenReturn(group("PAID", null));

        OrderShopVO detail = new OrderShopVO();
        service.enrich(detail, order, 7L);

        assertNull(detail.getActualTotal());
        assertEquals("支付已确认，但没有该子订单的权威实付分摊快照", detail.getActualTotalUnavailableReason());
        assertFalse(detail.getAfterSaleEligible());
        assertNull(detail.getRefundableFee());
    }

    @Test
    void legacyUnpaidOrderRemainsReadableButCannotContinueThroughANonexistentGroup() {
        Order order = order(303L, 1, 0, 600L);
        when(checkoutMapper.getPaymentGroupByOrder(303L, 7L)).thenReturn(null);

        OrderShopVO detail = new OrderShopVO();
        service.enrich(detail, order, 7L);

        assertEquals(303L, detail.getOrderId());
        assertNull(detail.getPaymentGroupId());
        assertEquals(List.of("CANCEL_UNPAID"), detail.getAvailableActions());
        assertEquals("历史订单没有有效支付组，不能通过新收银台继续付款", detail.getPaymentUnavailableReason());
        assertEquals("订单尚未支付", detail.getActualTotalUnavailableReason());
    }

    @Test
    void openUnexpiredGroupEnablesPayFromTheServerProjection() {
        Order order = order(404L, 1, 0, 300L);
        CheckoutPaymentGroupVO group = group("OPEN", 300L);
        group.setExpiresAtEpochMs(Instant.now().plusSeconds(300).toEpochMilli());
        when(checkoutMapper.getPaymentGroupByOrder(404L, 7L)).thenReturn(group);

        OrderShopVO detail = new OrderShopVO();
        service.enrich(detail, order, 7L);

        assertEquals("paid-group", detail.getPaymentGroupId());
        assertEquals(List.of("PAY", "CANCEL_UNPAID"), detail.getAvailableActions());
        assertNull(detail.getActualTotal());
    }

    @Test
    void merchantActionIsShipOnlyForPaidReadyOrdersAndNeverShowsConsumerPaymentActions() {
        Order order = order(606L, 2, 1, 1200L);
        CheckoutPaymentGroupVO group = group("PAID", 1100L);
        when(checkoutMapper.getPaymentGroupByOrder(606L, 7L)).thenReturn(group);
        when(checkoutMapper.hasUnresolvedRefundIntent("paid-group", 7L)).thenReturn(false);

        MerchantOrderSummaryVO summary = new MerchantOrderSummaryVO();
        service.enrichMerchant(summary, order, 7L, false);

        assertEquals(1100L, summary.getActualTotal());
        assertEquals(List.of("SHIP"), summary.getAvailableActions());
        assertFalse(summary.getAvailableActions().contains("PAY"));
        assertFalse(summary.getAvailableActions().contains("CANCEL_UNPAID"));
    }

    @Test
    void merchantCannotShipAnUnknownPaymentOrOrderWithOpenRefundIntent() {
        Order order = order(607L, 2, 1, 1200L);
        CheckoutPaymentGroupVO group = group("PAID", 1100L);
        when(checkoutMapper.getPaymentGroupByOrder(607L, 7L)).thenReturn(group);
        when(checkoutMapper.hasUnresolvedRefundIntent("paid-group", 7L)).thenReturn(true);

        MerchantOrderSummaryVO summary = new MerchantOrderSummaryVO();
        service.enrichMerchant(summary, order, 7L, false);

        assertTrue(summary.getAvailableActions().isEmpty());
        summary = new MerchantOrderSummaryVO();
        when(checkoutMapper.getPaymentGroupByOrder(608L, 7L)).thenReturn(group("UNKNOWN", 1200L));
        service.enrichMerchant(summary, order(608L, 2, 1, 1200L), 7L, false);
        assertTrue(summary.getAvailableActions().isEmpty());
    }

    @Test
    void mysqlSummaryAndDetailShareTheSameCurrentStatusAndPaymentProjection() {
        Order order = order(505L, 3, 1, 1100L);
        order.setCreateTime(java.util.Date.from(Instant.parse("2026-11-29T02:00:00Z")));
        CheckoutPaymentGroupVO group = group("PAID", 475L);
        when(checkoutMapper.getPaymentGroupByOrder(505L, 7L)).thenReturn(group);

        ConsumerOrderSummaryVO summary = new ConsumerOrderSummaryVO();
        summary.setOrderId(order.getOrderId());
        summary.setStatus(order.getStatus());
        summary.setIsPayed(order.getIsPayed());
        summary.setCreateTime(order.getCreateTime());
        summary.setVersion(order.getVersion());
        summary.setOrderItems(List.of(new OrderItemVO()));
        service.enrich(summary, order, 7L);

        OrderShopVO detail = new OrderShopVO();
        detail.setOrderId(order.getOrderId());
        detail.setStatus(order.getStatus());
        detail.setIsPayed(order.getIsPayed());
        detail.setCreateTime(order.getCreateTime());
        detail.setVersion(order.getVersion());
        detail.setOrderItems(List.of(new OrderItemVO()));
        service.enrich(detail, order, 7L);

        assertEquals(3, summary.getStatus());
        assertEquals(1, summary.getIsPayed());
        assertEquals(order.getCreateTime(), summary.getCreateTime());
        assertEquals(summary.getStatus(), detail.getStatus());
        assertEquals(summary.getIsPayed(), detail.getIsPayed());
        assertEquals(summary.getCreateTime(), detail.getCreateTime());
        assertEquals("paid-group", summary.getPaymentGroupId());
        assertEquals(summary.getPaymentGroupId(), detail.getPaymentGroupId());
        assertEquals(475L, summary.getActualTotal());
        assertEquals(summary.getActualTotal(), detail.getActualTotal());
        assertEquals(summary.getAvailableActions(), detail.getAvailableActions());
        assertEquals(List.of("CONFIRM_RECEIPT", "VIEW_LOGISTICS"), summary.getAvailableActions());
    }

    private Order order(long id, int status, int isPaid, long total) {
        Order order = new Order();
        order.setOrderId(id);
        order.setVersion(3L);
        order.setUserId(7L);
        order.setStatus(status);
        order.setIsPayed(isPaid);
        order.setTotal(total);
        return order;
    }

    private CheckoutPaymentGroupVO group(String status, Long orderPayableFee) {
        CheckoutPaymentGroupVO group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId("paid-group");
        group.setUserId(7L);
        group.setStatus(status);
        group.setSettlementAttemptId("verified-attempt");
        group.setOrderPayableFee(orderPayableFee);
        group.setExpiresAtEpochMs(Instant.now().plusSeconds(300).toEpochMilli());
        return group;
    }
}
