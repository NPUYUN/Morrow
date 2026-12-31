package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.order.dto.RefundResultEventDTO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.mapper.*;
import com.mall4j.cloud.order.model.*;
import com.mall4j.cloud.order.dto.merchant.ReturnInspectionInput;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Service replay boundaries; the accompanying SQL test verifies all closure predicates. */
class ReturnedOrderClosureServiceTest {
    private static final Instant NOW=Instant.parse("2026-12-31T00:00:00Z");
    private final AftersaleMapper aftersales=mock(AftersaleMapper.class);
    private final MerchantOrderQueryMapper orders=mock(MerchantOrderQueryMapper.class);
    private final ConsumerOrderQueryMapper items=mock(ConsumerOrderQueryMapper.class);
    private final ConsumerMessageOutbox messages=mock(ConsumerMessageOutbox.class);
    private final MarketingRefundOutboxService marketing=mock(MarketingRefundOutboxService.class);
    private MerchantAftersaleService service;
    private AftersaleEntity after;
    private AftersaleRefundAuthorization auth;

    @BeforeEach void service() {
        service=new MerchantAftersaleService(null,orders,items,null,null,aftersales,null,null,new ObjectMapper(),Clock.systemUTC());
        ReflectionTestUtils.setField(service,"consumerMessages",messages);
        ReflectionTestUtils.setField(service,"marketingRefundOutbox",marketing);
        auth=new AftersaleRefundAuthorization();auth.setAuthorizationId("auth-900");auth.setBusinessKey("aftersale:900");
        auth.setAftersaleId(900L);auth.setOrderId(500L);auth.setUserId(7L);auth.setShopId(200L);
        auth.setAmountFee(1000L);auth.setRefundGoodsFee(1000L);auth.setRefundFreightFee(0L);auth.setCurrency("CNY");
        after=new AftersaleEntity();after.setAftersaleId(900L);after.setOrderId(500L);after.setUserId(7L);after.setShopId(200L);
        after.setRefundAuthorizationId("auth-900");after.setRefundId("refund-900");after.setType("RETURN_REFUND");after.setStatus("COMPLETED");
        when(aftersales.getRefundAuthorization("aftersale:900","auth-900")).thenReturn(auth);
        when(aftersales.findFulfillmentGuard(500L)).thenReturn(500L);
        when(aftersales.lockFulfillmentGuard(500L)).thenReturn(500L);
        when(aftersales.lockMerchant(900L,200L)).thenReturn(after);
        Order order=new Order();order.setOrderId(500L);order.setUserId(7L);order.setShopId(200L);order.setVersion(9L);order.setStatus(3);order.setIsPayed(1);
        when(orders.selectOrder(500L,200L)).thenReturn(order);
    }

    @Test void trustedOriginalSuccessReplayRepairsOnlyClosureAndDoesNotRepeatAnyFinancialIntent() {
        when(aftersales.getRefundResultEvent("event-900")).thenReturn(stored("SUCCEEDED"));
        when(aftersales.closeFullyReturnedPaidOrder(500L,7L,200L,9L)).thenReturn(1,0);

        assertTrue(service.receiveRefundResult(event("SUCCEEDED")));
        assertTrue(service.receiveRefundResult(event("SUCCEEDED")));

        verify(aftersales,times(2)).closeFullyReturnedPaidOrder(500L,7L,200L,9L);
        verify(messages,times(1)).order(500L,"CANCELLED");
        verify(aftersales,never()).insertRefundResultEvent(any());
        verifyNoRepeatedMoneyRightsOrStock();
    }

    @Test void replayedFailureOrDifferentPayloadCannotRepairClosure() {
        when(aftersales.getRefundResultEvent("event-900")).thenReturn(stored("FAILED"));
        assertTrue(service.receiveRefundResult(event("FAILED")));
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(ApiV1Exception.class,
                ()->service.receiveRefundResult(event("SUCCEEDED"))).getCode());
        verify(aftersales,never()).closeFullyReturnedPaidOrder(anyLong(),anyLong(),anyLong(),anyLong());
        verifyNoInteractions(messages);
        verifyNoRepeatedMoneyRightsOrStock();
    }

    @Test void firstSuccessfulRefundPersistsLedgerAndStockIntentBeforeConditionalClosure() {
        after.setStatus("REFUNDING");
        when(aftersales.insertRefundResultEvent(any())).thenReturn(1);
        when(aftersales.countHeldRefundLedger(900L)).thenReturn(1);
        when(aftersales.updateRefundOutcome(900L,"auth-900","COMPLETED","refund-900")).thenReturn(1);
        OrderItem item=new OrderItem();item.setOrderItemId(701L);item.setSkuId(8701L);
        when(items.selectOwnedOrderItems(List.of(500L),7L)).thenReturn(List.of(item));
        var returned=new AftersaleReturnEntity();returned.setInspectionJson("{\"receivedQuantities\":[{\"orderItemId\":\"701\",\"quantity\":1,\"resellableQuantity\":1}]}");
        when(aftersales.getReturnInfo(900L)).thenReturn(returned);
        when(aftersales.insertRestockOutbox(anyList())).thenReturn(1);
        when(aftersales.closeFullyReturnedPaidOrder(500L,7L,200L,9L)).thenReturn(1);
        when(aftersales.insertEvent(any())).thenAnswer(call->{((AftersaleEventEntity)call.getArgument(0)).setEventId(1L);return 1;});

        assertTrue(service.receiveRefundResult(event("SUCCEEDED")));

        var order=inOrder(aftersales);
        order.verify(aftersales).setRefundLedgerOutcome(900L,"SUCCEEDED");
        order.verify(aftersales).insertRestockOutbox(anyList());
        order.verify(aftersales).closeFullyReturnedPaidOrder(500L,7L,200L,9L);
        verify(marketing,times(1)).enqueue(auth,"refund-900");
        verify(messages,times(1)).order(500L,"CANCELLED");
    }

    @Test void shippedRefundOnlyRemainsUnchangedOnDuplicateSuccess() {
        after.setType("REFUND_ONLY");
        when(aftersales.getRefundResultEvent("event-900")).thenReturn(stored("SUCCEEDED"));
        assertTrue(service.receiveRefundResult(event("SUCCEEDED")));
        verify(aftersales,never()).closeFullyReturnedPaidOrder(anyLong(),anyLong(),anyLong(),anyLong());
        verifyNoRepeatedMoneyRightsOrStock();
    }

    @Test void mixedResellableQuantityIsAcceptedOnlyWithTheCorrectOverallFlag() {
        var requested=new AftersaleItemEntity();requested.setOrderItemId(701L);requested.setQuantity(2);
        var line=new ReturnInspectionInput.Line();line.setOrderItemId("701");line.setQuantity(2);line.setResellableQuantity(1);
        var input=new ReturnInspectionInput();input.setReceived(true);input.setResellable(false);input.setReceivedQuantities(List.of(line));
        assertDoesNotThrow(()->ReflectionTestUtils.invokeMethod(service,"validateInspectionLines",input,List.of(requested)));
        input.setResellable(true);
        assertThrows(ApiV1Exception.class,()->ReflectionTestUtils.invokeMethod(service,"validateInspectionLines",input,List.of(requested)));
        verifyNoInteractions(marketing,messages);
    }

    private void verifyNoRepeatedMoneyRightsOrStock() {
        verify(aftersales,never()).updateRefundOutcome(anyLong(),anyString(),anyString(),anyString());
        verify(aftersales,never()).setRefundLedgerOutcome(anyLong(),anyString());
        verify(aftersales,never()).insertRestockOutbox(anyList());
        verify(aftersales,never()).insertRefundAuthorization(any());
        verify(aftersales,never()).insertRefundOutbox(any());
        verifyNoInteractions(marketing);
    }

    private RefundResultEventDTO event(String status) {
        return new RefundResultEventDTO("event-900","auth-900","aftersale:900","refund-900",status,1000L,"CNY","TEST",null,1L,NOW,null);
    }
    private AftersaleRefundResultEvent stored(String status) {
        var event=new AftersaleRefundResultEvent();event.setEventId("event-900");event.setAuthorizationId("auth-900");
        event.setRefundId("refund-900");event.setStatus(status);event.setAmountFee(1000L);event.setCurrency("CNY");
        event.setEventVersion(1L);event.setOccurredAt(Date.from(NOW));return event;
    }
}
