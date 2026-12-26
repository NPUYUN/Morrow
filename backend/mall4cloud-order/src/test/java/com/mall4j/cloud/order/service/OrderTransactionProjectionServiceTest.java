package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.api.order.bo.ProductOrderItemReviewStatusBO;
import com.mall4j.cloud.api.order.dto.ProductReviewStatusQueryDTO;
import com.mall4j.cloud.api.order.feign.ProductReviewStatusFeignClient;
import com.mall4j.cloud.api.vo.search.EsOrderVO;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.mapper.OrderItemRefundTotal;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItemSettlementSnapshot;
import com.mall4j.cloud.order.model.OrderSettlementSnapshot;
import com.mall4j.cloud.order.vo.OrderItemVO;
import com.mall4j.cloud.order.vo.OrderShopVO;
import com.mall4j.cloud.order.vo.app.ConsumerOrderSummaryVO;
import com.mall4j.cloud.order.vo.merchant.MerchantOrderSummaryVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.exception.ApiV1Exception;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderTransactionProjectionServiceTest {
    @Mock private CheckoutMapper checkoutMapper;
    @Mock private PaymentRefundGuard refundGuard;
    @Mock private AftersaleMapper aftersaleMapper;
    @Mock private OrderMapper orderMapper;
    @Mock private ProductReviewStatusFeignClient reviewStatusClient;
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
        when(refundGuard.hasUnresolved("paid-group", 7L)).thenReturn(false);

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
        when(refundGuard.hasUnresolved("paid-group", 7L)).thenReturn(true);

        MerchantOrderSummaryVO summary = new MerchantOrderSummaryVO();
        service.enrichMerchant(summary, order, 7L, false);

        assertTrue(summary.getAvailableActions().isEmpty());
        summary = new MerchantOrderSummaryVO();
        when(checkoutMapper.getPaymentGroupByOrder(608L, 7L)).thenReturn(group("UNKNOWN", 1200L));
        service.enrichMerchant(summary, order(608L, 2, 1, 1200L), 7L, false);
        assertTrue(summary.getAvailableActions().isEmpty());
    }

    @Test
    void merchantStopsOfferingShipmentAsSoonAsCancellationIsAccepted() {
        Order order = order(609L, 2, 1, 1200L);
        when(checkoutMapper.getPaymentGroupByOrder(609L, 7L)).thenReturn(group("PAID", 1100L));
        when(aftersaleMapper.hasBlockingAftersaleSnapshot(609L)).thenReturn(true);

        MerchantOrderSummaryVO summary = new MerchantOrderSummaryVO();
        service.enrichMerchant(summary, order, 7L, false);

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

    @Test
    void completedLegacyOrdersWithMoreThanHundredLinesUseBoundedReviewQueries() {
        Order order = order(799L, 5, 1, 1000L);
        order.setFinallyTime(java.util.Date.from(Instant.now()));
        List<OrderItemVO> lines = java.util.stream.LongStream.rangeClosed(1, 101).mapToObj(id -> {
            OrderItemVO line = new OrderItemVO(); line.setOrderItemId(id); line.setCount(1); return line;
        }).toList();
        when(reviewStatusClient.getOrderItemReviewStatuses(any())).thenAnswer(call -> {
            ProductReviewStatusQueryDTO query = call.getArgument(0);
            assertTrue(query.getOrderItemIds().size() <= 100);
            assertEquals(7L, query.getUserId());
            return ServerResponseEntity.success(query.getOrderItemIds().stream().map(id -> {
                ProductOrderItemReviewStatusBO state = new ProductOrderItemReviewStatusBO();
                state.setOrderItemId(id); state.setHasPrimaryReview(false); state.setHasAppendReview(false);
                return state;
            }).toList());
        });
        OrderShopVO detail = new OrderShopVO(); detail.setOrderItems(lines);

        service.enrich(detail, order, 7L);

        assertTrue(lines.stream().allMatch(line -> Boolean.TRUE.equals(line.getReviewable())));
        verify(reviewStatusClient, times(2)).getOrderItemReviewStatuses(any());
    }

    @Test
    void afterSaleLineAmountSubtractsSuccessfulAndReservedRefundsAndReviewUsesProductOwnedState() {
        Order order = order(700L, 5, 1, 29_900L);
        order.setFinallyTime(java.util.Date.from(Instant.now()));
        CheckoutPaymentGroupVO group = group("PAID", 28_600L);
        when(checkoutMapper.getPaymentGroupByOrder(700L, 7L)).thenReturn(group);
        OrderSettlementSnapshot settlement = new OrderSettlementSnapshot();
        settlement.setOrderId(700L); settlement.setUserId(7L); settlement.setQuoteId("quote-1");
        settlement.setShopId(200L); settlement.setSource("SERVER_CHECKOUT_SNAPSHOT");
        settlement.setGoodsFee(29_900L); settlement.setDiscountFee(2_100L); settlement.setPointsFee(0L);
        settlement.setFreightFee(800L); settlement.setPayableFee(28_600L);
        when(checkoutMapper.getOrderSettlementSnapshot(700L, 7L)).thenReturn(settlement);
        OrderItemSettlementSnapshot allocation = new OrderItemSettlementSnapshot();
        allocation.setOrderItemId(701L); allocation.setOrderId(700L); allocation.setQuantity(4);
        allocation.setUserId(7L); allocation.setShopId(200L); allocation.setGrossGoodsFee(29_900L);
        allocation.setPaidGoodsFee(27_800L); allocation.setSource("SERVER_CHECKOUT_SNAPSHOT"); allocation.setQuoteId("quote-1");
        when(checkoutMapper.getOrderItemSettlementSnapshots(700L, 7L)).thenReturn(List.of(allocation));
        OrderItemRefundTotal refund = new OrderItemRefundTotal();
        refund.setOrderItemId(701L); refund.setRefundedFee(5_000L); refund.setRefundedQuantity(1);
        refund.setReservedFee(3_000L); refund.setReservedQuantity(1);
        when(checkoutMapper.getOrderItemRefundTotals(List.of(701L), 7L)).thenReturn(List.of(refund));
        ProductOrderItemReviewStatusBO review = new ProductOrderItemReviewStatusBO();
        review.setOrderItemId(701L); review.setHasPrimaryReview(true); review.setHasAppendReview(false);
        review.setPrimaryReviewCreatedAt(java.util.Date.from(Instant.now().minusSeconds(5L * 24 * 60 * 60)));
        when(reviewStatusClient.getOrderItemReviewStatuses(any())).thenReturn(ServerResponseEntity.success(List.of(review)));

        OrderItemVO line = new OrderItemVO();
        line.setOrderItemId(701L); line.setCount(4);
        OrderShopVO detail = new OrderShopVO(); detail.setOrderItems(List.of(line));
        service.enrich(detail, order, 7L);

        assertEquals(27_800L, line.getPaidGoodsFee());
        assertEquals(5_000L, line.getRefundedFee());
        assertEquals(1, line.getRefundedQuantity());
        assertEquals(19_800L, line.getRefundableFee());
        assertEquals(2, line.getRefundableQuantity());
        assertTrue(line.getAfterSaleEligible());
        assertFalse(line.getReviewable());
        assertTrue(line.getAppendReviewable());
        assertEquals(19_800L, detail.getRefundableFee());
        assertEquals(2, detail.getRefundableQuantity());
        assertTrue(detail.getAvailableActions().contains("APPLY_AFTERSALE"));
        assertTrue(detail.getAvailableActions().contains("APPEND_REVIEW"));

        refund.setReservedFee(-1L);
        service.enrich(detail, order, 7L);
        assertNull(line.getRefundableFee(), "invalid ledger must not inflate a refund allowance");
        assertFalse(line.getAfterSaleEligible());
        assertFalse(detail.getAvailableActions().contains("APPLY_AFTERSALE"));
    }

    @Test
    void completedOrderDoesNotReportReviewDeniedWhenProductStateIsUnavailable() {
        Order order = order(800L, 5, 1, 100L);
        order.setFinallyTime(java.util.Date.from(Instant.now()));
        when(checkoutMapper.getPaymentGroupByOrder(800L, 7L)).thenReturn(group("PAID", 100L));
        OrderSettlementSnapshot settlement = new OrderSettlementSnapshot();
        settlement.setOrderId(800L); settlement.setUserId(7L); settlement.setShopId(200L); settlement.setQuoteId("quote-800");
        settlement.setGoodsFee(100L); settlement.setDiscountFee(0L); settlement.setPointsFee(0L);
        settlement.setFreightFee(0L); settlement.setPayableFee(100L); settlement.setSource("SERVER_CHECKOUT_SNAPSHOT");
        when(checkoutMapper.getOrderSettlementSnapshot(800L, 7L)).thenReturn(settlement);
        OrderItemSettlementSnapshot allocation = new OrderItemSettlementSnapshot();
        allocation.setOrderItemId(801L); allocation.setOrderId(800L); allocation.setUserId(7L); allocation.setShopId(200L);
        allocation.setQuantity(1); allocation.setGrossGoodsFee(100L); allocation.setPaidGoodsFee(100L);
        allocation.setQuoteId("quote-800"); allocation.setSource("SERVER_CHECKOUT_SNAPSHOT");
        when(checkoutMapper.getOrderItemSettlementSnapshots(800L, 7L)).thenReturn(List.of(allocation));
        when(checkoutMapper.getOrderItemRefundTotals(List.of(801L), 7L)).thenReturn(List.of());
        OrderItemVO item = new OrderItemVO(); item.setOrderItemId(801L); item.setCount(1);
        OrderShopVO detail = new OrderShopVO(); detail.setOrderItems(List.of(item));

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.enrich(detail, order, 7L));

        assertEquals("SERVICE_UNAVAILABLE", error.getCode());
    }

    private Order order(long id, int status, int isPaid, long total) {
        Order order = new Order();
        order.setOrderId(id);
        order.setVersion(3L);
        order.setUserId(7L);
        order.setShopId(200L);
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
