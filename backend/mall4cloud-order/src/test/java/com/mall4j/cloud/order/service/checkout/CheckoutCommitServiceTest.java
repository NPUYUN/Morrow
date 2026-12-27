package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.api.product.feign.SkuStockLockFeignClient;
import com.mall4j.cloud.api.product.feign.StockConsumptionResult;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.CheckoutQuoteEntity;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.CheckoutTrade;
import com.mall4j.cloud.order.service.OrderAddrService;
import com.mall4j.cloud.order.service.OrderService;
import com.mall4j.cloud.order.service.checkout.CheckoutSettlementAllocationService;
import com.mall4j.cloud.order.service.CartCleanupPolicy;
import com.mall4j.cloud.order.dto.app.BuyNowQuoteRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutCommitServiceTest {
    @Mock private CheckoutMapper checkoutMapper;
    @Mock private ReplacementRecoveryJournal recovery;
    @Mock private com.mall4j.cloud.order.service.CommercialSettlementService commercialSettlement;
    @Mock private org.springframework.jdbc.core.JdbcTemplate commercialJdbc;
    @Mock private FreightPricingService freightPricing;
    @Mock private CheckoutQuoteFactory quoteFactory;
    @Mock private CheckoutPricingService pricingService;
    @Mock private OrderService orderService;
    @Mock private CheckoutSettlementAllocationService settlementAllocationService;
    @Mock private OrderAddrService orderAddrService;
    @Mock private UserAddrFeignClient userAddrFeignClient;
    @Mock private SkuStockLockFeignClient skuStockLockFeignClient;
    @Mock private ObjectMapper objectMapper;
    @InjectMocks private CheckoutCommitService service;

    @Test
    void expiredQuoteDoesNotReachOrderSubmission() {
        CheckoutQuoteEntity quote = quote(Instant.now().minusSeconds(1).toEpochMilli());
        when(checkoutMapper.lockQuote("q", 7L)).thenReturn(quote);

        CheckoutException error = assertThrows(CheckoutException.class, () -> service.commit(7L, "q", "token-1234567890123456"));

        assertEquals("QUOTE_EXPIRED", error.getReason());
        verifyNoInteractions(orderService, pricingService);
        verify(checkoutMapper, never()).insertPaymentGroup(any());
    }

    @Test
    void cachedMarketingQuoteCannotBypassTheDefaultOffTransactionBoundary() {
        CheckoutQuoteEntity quote = quote(Instant.now().plusSeconds(60).toEpochMilli());
        when(checkoutMapper.lockQuote("q", 7L)).thenReturn(quote);
        when(quoteFactory.readSnapshot(any())).thenReturn(new CheckoutQuoteSnapshot(
                "q", "token", "9", List.of("11"), List.of(), 100, 10, 0, 0, 90,
                List.of(), 0, Map.of(), Map.of(), "CART", null, null, null));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.commit(7L, "q", "token-1234567890123456"));

        assertEquals("COUPON_UNAVAILABLE", error.getReason());
        verifyNoInteractions(orderService, pricingService, settlementAllocationService, skuStockLockFeignClient);
        verify(checkoutMapper, never()).insertPaymentGroup(any());
    }

    @Test
    void changedPriceReturnsBeforeAnyChildOrderIsCreated() {
        CheckoutQuoteEntity quote = quote(Instant.now().plusSeconds(60).toEpochMilli());
        CheckoutQuoteSnapshot stored = snapshot(500L);
        CheckoutQuoteSnapshot current = snapshot(550L);
        when(checkoutMapper.lockQuote("q", 7L)).thenReturn(quote);
        when(quoteFactory.readRequest("request")).thenReturn(new CheckoutQuoteRequest());
        when(quoteFactory.readSnapshot("snapshot")).thenReturn(stored);
        when(pricingService.price(eq(7L), any(CheckoutQuoteRequest.class), eq("q"), eq("token-1234567890123456")))
                .thenReturn(new CheckoutPricingResult(current, null));

        CheckoutException error = assertThrows(CheckoutException.class, () -> service.commit(7L, "q", "token-1234567890123456"));

        assertEquals("PRICE_CHANGED", error.getReason());
        verify(orderService, never()).submit(anyLong(), any());
        verify(checkoutMapper, never()).insertPaymentGroup(any());
    }

    @Test
    void childOrderSubmissionFailureCannotCreatePaymentGroup() {
        CheckoutQuoteEntity quote = quote(Instant.now().plusSeconds(60).toEpochMilli());
        CheckoutQuoteSnapshot same = snapshot(500L);
        when(checkoutMapper.lockQuote("q", 7L)).thenReturn(quote);
        when(quoteFactory.readRequest("request")).thenReturn(new CheckoutQuoteRequest());
        when(quoteFactory.readSnapshot("snapshot")).thenReturn(same);
        when(pricingService.price(eq(7L), any(CheckoutQuoteRequest.class), eq("q"), eq("token-1234567890123456")))
                .thenReturn(new CheckoutPricingResult(same, null));
        when(checkoutMapper.markQuoteSubmitted("q", 7L)).thenReturn(1);
        when(orderService.submit(7L, null, CartCleanupPolicy.DELETE_PURCHASED_ITEMS)).thenThrow(new IllegalStateException("one shop failed validation"));

        assertThrows(IllegalStateException.class, () -> service.commit(7L, "q", "token-1234567890123456"));

        verify(checkoutMapper, never()).insertPaymentGroup(any());
        verify(checkoutMapper, never()).insertPaymentGroupOrders(anyString(), anyList());
    }

    @Test
    void successfulTwoShopSubmitCreatesOneSharedPaymentGroup() throws Exception {
        String frontendKey = "51bcb39b-c4b8-4ad0-9c2e-543016c851a2";
        CheckoutQuoteEntity quote = quote(Instant.now().plusSeconds(60).toEpochMilli());
        CheckoutQuoteSnapshot twoShopSnapshot = twoShopSnapshot();
        when(checkoutMapper.lockQuote("q", 7L)).thenReturn(quote);
        when(quoteFactory.readRequest("request")).thenReturn(new CheckoutQuoteRequest());
        when(quoteFactory.readSnapshot("snapshot")).thenReturn(twoShopSnapshot);
        when(pricingService.price(eq(7L), any(CheckoutQuoteRequest.class), eq("q"), eq("token-1234567890123456")))
                .thenReturn(new CheckoutPricingResult(twoShopSnapshot, null));
        when(checkoutMapper.markQuoteSubmitted("q", 7L)).thenReturn(1);
        when(orderService.submit(7L, null, CartCleanupPolicy.DELETE_PURCHASED_ITEMS)).thenReturn(List.of(101L, 202L));
        when(objectMapper.writeValueAsString(any())).thenReturn("result-json");
        when(checkoutMapper.completeSubmission(7L, frontendKey, "result-json")).thenReturn(1);

        var result = service.commit(7L, "q", frontendKey);

        assertEquals(2, result.orders().size());
        assertEquals(500L, result.payableFee());
        ArgumentCaptor<com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO> group =
                ArgumentCaptor.forClass(com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO.class);
        verify(checkoutMapper).insertPaymentGroup(group.capture());
        assertEquals(500L, group.getValue().getPayableFee());
        verify(checkoutMapper).insertPaymentGroupOrders(eq(group.getValue().getPaymentGroupId()), eq(List.of(
                new com.mall4j.cloud.order.model.CheckoutPaymentGroupOrder(101L, 200L),
                new com.mall4j.cloud.order.model.CheckoutPaymentGroupOrder(202L, 300L))));
    }

    @Test
    void zeroPayableSubmissionConsumesStockAndCompletesWithoutAnExternalAttempt() throws Exception {
        String key = "zero-payable-frontend-key";
        CheckoutQuoteSnapshot free = snapshot(0L);
        when(checkoutMapper.lockQuote("q", 7L)).thenReturn(quote(Instant.now().plusSeconds(60).toEpochMilli()));
        when(quoteFactory.readRequest("request")).thenReturn(new CheckoutQuoteRequest());
        when(quoteFactory.readSnapshot("snapshot")).thenReturn(free);
        when(pricingService.price(eq(7L), any(), eq("q"), anyString()))
                .thenReturn(new CheckoutPricingResult(free, null));
        when(checkoutMapper.markQuoteSubmitted("q", 7L)).thenReturn(1);
        when(orderService.submit(7L, null, CartCleanupPolicy.DELETE_PURCHASED_ITEMS)).thenReturn(List.of(101L));
        doAnswer(invocation -> {
            CheckoutTrade trade = invocation.getArgument(0);
            trade.setTradeId(42L);
            return 1;
        }).when(checkoutMapper).insertTrade(any());
        StockConsumptionResult stock = new StockConsumptionResult();
        stock.setOrders(List.of(new StockConsumptionResult.OrderResult("101", "CONSUMED")));
        when(skuStockLockFeignClient.consume(List.of(101L))).thenReturn(ServerResponseEntity.success(stock));
        when(checkoutMapper.transitionPaymentGroup(anyString(), eq(7L), eq("OPEN"), eq("PAID"), anyString()))
                .thenReturn(1);
        when(objectMapper.writeValueAsString(any())).thenReturn("free-result");
        when(checkoutMapper.completeSubmission(7L, key, "free-result")).thenReturn(1);

        var result = service.commit(7L, "q", key);

        assertEquals(0L, result.payableFee());
        assertEquals("42", result.tradeId());
        assertEquals("SUCCEEDED", result.status());
        var calls = inOrder(skuStockLockFeignClient, checkoutMapper, orderService);
        calls.verify(skuStockLockFeignClient).consume(List.of(101L));
        calls.verify(checkoutMapper).transitionPaymentGroup(eq(result.paymentGroupId()), eq(7L), eq("OPEN"),
                eq("PAID"), argThat(value -> value.startsWith("zero") && value.length() == 36));
        calls.verify(orderService).completeZeroAmountOrders(List.of(101L));
        calls.verify(checkoutMapper).setTradeActiveGroup(any(), eq(result.paymentGroupId()), eq("SUCCEEDED"));
    }

    @Test
    void freeSubmissionCannotCompleteWhenAStockReservationWasAlreadyReleased() {
        CheckoutQuoteSnapshot free = snapshot(0L);
        when(checkoutMapper.lockQuote("q", 7L)).thenReturn(quote(Instant.now().plusSeconds(60).toEpochMilli()));
        when(quoteFactory.readRequest("request")).thenReturn(new CheckoutQuoteRequest());
        when(quoteFactory.readSnapshot("snapshot")).thenReturn(free);
        when(pricingService.price(eq(7L), any(), eq("q"), anyString()))
                .thenReturn(new CheckoutPricingResult(free, null));
        when(checkoutMapper.markQuoteSubmitted("q", 7L)).thenReturn(1);
        when(orderService.submit(7L, null, CartCleanupPolicy.DELETE_PURCHASED_ITEMS)).thenReturn(List.of(101L));
        StockConsumptionResult stock = new StockConsumptionResult();
        stock.setOrders(List.of(new StockConsumptionResult.OrderResult("101", "RELEASED")));
        when(skuStockLockFeignClient.consume(List.of(101L))).thenReturn(ServerResponseEntity.success(stock));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.commit(7L, "q", "zero-payable-frontend-key"));

        assertEquals("STOCK_STATE_CONFLICT", error.getReason());
        verify(orderService, never()).updateByToPaySuccess(anyList());
        verify(orderService, never()).completeZeroAmountOrders(anyList());
        verify(checkoutMapper, never()).completeSubmission(anyLong(), anyString(), anyString());
    }

    @Test
    void buyNowRepricesFromPersistedSkuInputAndSubmitsWithoutCartCleanup() throws Exception {
        String key = "buy-now-client-key-123456";
        CheckoutQuoteEntity quote = quote(Instant.now().plusSeconds(60).toEpochMilli());
        CheckoutQuoteSnapshot buyNow = buyNowSnapshot(500L);
        when(checkoutMapper.lockQuote("q", 7L)).thenReturn(quote);
        when(quoteFactory.readSnapshot("snapshot")).thenReturn(buyNow);
        when(quoteFactory.readBuyNowRequest("request")).thenReturn(new BuyNowQuoteRequest());
        when(pricingService.priceBuyNow(eq(7L), any(BuyNowQuoteRequest.class), eq("q"), eq("token-1234567890123456")))
                .thenReturn(new CheckoutPricingResult(buyNow, null));
        when(checkoutMapper.markQuoteSubmitted("q", 7L)).thenReturn(1);
        when(orderService.submit(7L, null, CartCleanupPolicy.NONE)).thenReturn(List.of(101L));
        doAnswer(invocation -> {
            CheckoutTrade trade = invocation.getArgument(0);
            trade.setTradeId(42L);
            return 1;
        }).when(checkoutMapper).insertTrade(any());
        when(objectMapper.writeValueAsString(any())).thenReturn("buy-now-result");
        when(checkoutMapper.completeSubmission(7L, key, "buy-now-result")).thenReturn(1);

        var result = service.commit(7L, "q", key);

        assertEquals(List.of("101"), result.orders().stream().map(order -> order.orderId()).toList());
        assertEquals("42", result.tradeId());
        verify(pricingService).priceBuyNow(eq(7L), any(BuyNowQuoteRequest.class), eq("q"), eq("token-1234567890123456"));
        verify(orderService).submit(7L, null, CartCleanupPolicy.NONE);
        verify(orderService, never()).submit(eq(7L), any());
    }

    @Test
    void losingBuyNowQuoteConsumptionRaceCannotCreateASecondOrder() {
        CheckoutQuoteSnapshot buyNow = buyNowSnapshot(500L);
        when(checkoutMapper.lockQuote("q", 7L)).thenReturn(quote(Instant.now().plusSeconds(60).toEpochMilli()));
        when(quoteFactory.readSnapshot("snapshot")).thenReturn(buyNow);
        when(quoteFactory.readBuyNowRequest("request")).thenReturn(new BuyNowQuoteRequest());
        when(pricingService.priceBuyNow(eq(7L), any(BuyNowQuoteRequest.class), eq("q"), anyString()))
                .thenReturn(new CheckoutPricingResult(buyNow, null));
        when(checkoutMapper.markQuoteSubmitted("q", 7L)).thenReturn(0);

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.commit(7L, "q", "buy-now-client-key-123456"));

        assertEquals("QUOTE_ALREADY_SUBMITTED", error.getReason());
        verify(orderService, never()).submit(anyLong(), any(), any(CartCleanupPolicy.class));
        verify(checkoutMapper, never()).insertTrade(any());
    }

    @Test
    void buyNowPriceChangeRequiresNewQuoteBeforeAnyOrderIsCreated() {
        CheckoutQuoteSnapshot saved = buyNowSnapshot(500L);
        CheckoutQuoteSnapshot current = buyNowSnapshot(550L);
        when(checkoutMapper.lockQuote("q", 7L)).thenReturn(quote(Instant.now().plusSeconds(60).toEpochMilli()));
        when(quoteFactory.readSnapshot("snapshot")).thenReturn(saved);
        when(quoteFactory.readBuyNowRequest("request")).thenReturn(new BuyNowQuoteRequest());
        when(pricingService.priceBuyNow(eq(7L), any(BuyNowQuoteRequest.class), eq("q"), anyString()))
                .thenReturn(new CheckoutPricingResult(current, null));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.commit(7L, "q", "buy-now-client-key-123456"));

        assertEquals("PRICE_CHANGED", error.getReason());
        verify(orderService, never()).submit(anyLong(), any(), any(CartCleanupPolicy.class));
        verify(checkoutMapper, never()).insertTrade(any());
    }

    @Test
    void replacementCannotReuseSourceOrdersAfterAnotherQuoteConsumedTheirActiveLinks() {
        CheckoutQuoteRequest request = new CheckoutQuoteRequest();
        request.setAddressId("9");
        CheckoutQuoteSnapshot replacement = replacementSnapshot();
        CheckoutPaymentGroupVO oldGroup = replacedGroup();
        when(checkoutMapper.lockQuote("q", 7L)).thenReturn(quote(Instant.now().plusSeconds(60).toEpochMilli()));
        when(quoteFactory.readRequest("request")).thenReturn(request);
        when(quoteFactory.readSnapshot("snapshot")).thenReturn(replacement);
        when(checkoutMapper.lockPaymentGroup("source-group")).thenReturn(oldGroup);
        when(userAddrFeignClient.getUserAddrByAddrId(9L)).thenReturn(ServerResponseEntity.success(new UserAddrVO()));
        // The locking read observes the first replacement's committed deactivation.
        when(checkoutMapper.lockPaymentGroupOrderIds("source-group")).thenReturn(List.of());

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.commit(7L, "q", "other-replacement-key"));

        assertEquals("PRICE_CHANGED", error.getReason());
        verify(checkoutMapper, never()).insertPaymentGroup(any());
        verify(checkoutMapper, never()).setTradeActiveGroup(any(), anyString(), anyString());
        verify(orderAddrService, never()).save(any());
    }

    @Test
    void replacementOfCancelledGroupKeepsTheTradeAndOrdersWithoutReservingStockAgain() throws Exception {
        CheckoutQuoteRequest request = new CheckoutQuoteRequest();
        request.setAddressId("9");
        CheckoutPaymentGroupVO oldGroup = replacedGroup();
        CheckoutQuoteSnapshot replacement = replacementSnapshot();
        oldGroup.setExpiresAtEpochMs(replacement.replacementPaymentDeadlineEpochMs());
        Order order = new Order();
        order.setOrderId(101L);
        order.setStatus(1);
        order.setIsPayed(0);
        order.setTotal(500L);
        order.setShopId(1L);
        when(checkoutMapper.lockQuote("q", 7L)).thenReturn(quote(Instant.now().plusSeconds(60).toEpochMilli()));
        when(quoteFactory.readRequest("request")).thenReturn(request);
        when(quoteFactory.readSnapshot("snapshot")).thenReturn(replacement);
        when(checkoutMapper.lockPaymentGroup("source-group")).thenReturn(oldGroup);
        when(checkoutMapper.lockPaymentGroupOrderIds("source-group")).thenReturn(List.of(101L));
        UserAddrVO address = new UserAddrVO(); address.setProvinceId(61L);
        when(userAddrFeignClient.getUserAddrByAddrId(9L)).thenReturn(ServerResponseEntity.success(address));
        when(orderService.getOrderByOrderIdAndUserId(101L, 7L)).thenReturn(order);
        var prior = new com.mall4j.cloud.order.model.OrderSettlementSnapshot();
        prior.setGoodsFee(500L); prior.setPayableFee(500L);
        when(checkoutMapper.getOrderSettlementSnapshot(101L, 7L)).thenReturn(prior);
        when(commercialJdbc.queryForList(startsWith("SELECT order_item_id,sku_id"), eq(101L), eq(7L)))
                .thenReturn(List.of(Map.of("order_item_id", 701L, "sku_id", 1001L, "count", 1, "price", 500L, "spu_total_amount", 500L)));
        when(pricingService.commercialPrice(7L, 1001L, 1, List.of(701L))).thenReturn(replacement.shops().get(0).items().get(0).commercialPrice());
        when(freightPricing.require(eq(1L), eq(61L), eq(500L), any())).thenReturn(
                new FreightPricingService.Result("AVAILABLE", 0L, null, 500L, null, 1, "61"));
        when(pricingService.replacementTerms(eq(7L), eq("source-group"), same(request), anyList())).thenReturn(replacement);
        when(checkoutMapper.updateUnpaidOrderTotal(101L, 7L, 500L, 500L)).thenReturn(1);
        when(commercialJdbc.update(startsWith("UPDATE order_item SET"), eq(500L), eq(500L), eq(101L), eq(7L), eq(1001L), eq(1))).thenReturn(1);
        when(checkoutMapper.markQuoteSubmitted("q", 7L)).thenReturn(1);
        when(objectMapper.writeValueAsString(any())).thenReturn("replacement-result");
        when(checkoutMapper.completeSubmission(7L, "replacement-client-key", "replacement-result")).thenReturn(1);

        var result = service.commit(7L, "q", "replacement-client-key");

        assertEquals("42", result.tradeId());
        assertEquals("PENDING", result.status());
        assertEquals(Instant.ofEpochMilli(oldGroup.getExpiresAtEpochMs()), result.expiresAt());
        assertEquals(List.of("101"), result.orders().stream().map(item -> item.orderId()).toList());
        verify(orderService, never()).submit(anyLong(), any());
        verifyNoInteractions(skuStockLockFeignClient);
        verify(checkoutMapper).deactivatePaymentGroupOrders("source-group", List.of(101L));
    }

    private CheckoutPaymentGroupVO replacedGroup() {
        CheckoutPaymentGroupVO group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId("source-group");
        group.setTradeId(42L);
        group.setUserId(7L);
        group.setStatus("REPLACED");
        group.setExpiresAtEpochMs(Instant.now().plusSeconds(600).toEpochMilli());
        return group;
    }

    private CheckoutQuoteSnapshot replacementSnapshot() {
        var price = new com.mall4j.cloud.api.product.vo.CommercialPrice("1001", "1", 500L,
                null, null, null, null, null, null, 500L, "BASE");
        var item = new CheckoutQuoteSnapshot.Item(null, "11", "1001", "course", "standard", "image",
                1, 500L, 500L, 3, "BASE", price);
        CheckoutQuoteSnapshot.Shop shop = new CheckoutQuoteSnapshot.Shop("1", "shop", List.of(item),
                500L, 0, 0, 0, 500L, 0, 0, new CheckoutQuoteSnapshot.FreightBasis(1, "61", 500L, null, 0L));
        return new CheckoutQuoteSnapshot("q", "token-1234567890123456", "9", List.of(), List.of(shop),
                500L, 0, 0, 0, 500L, List.of(), 0, Map.of(), Map.of(),
                "REPLACEMENT", "source-group", List.of("101"), Instant.now().plusSeconds(600).toEpochMilli());
    }

    private CheckoutQuoteEntity quote(long expiresAt) {
        CheckoutQuoteEntity quote = new CheckoutQuoteEntity();
        quote.setQuoteId("q");
        quote.setUserId(7L);
        quote.setSubmitToken("token-1234567890123456");
        quote.setStatus("CREATED");
        quote.setExpiresAtEpochMs(expiresAt);
        quote.setRequestJson("request");
        quote.setSnapshotJson("snapshot");
        return quote;
    }

    private CheckoutQuoteSnapshot snapshot(long amount) {
        CheckoutQuoteSnapshot.Shop shop = new CheckoutQuoteSnapshot.Shop("1", "shop", List.of(), amount, 0, 0, 0, amount);
        return new CheckoutQuoteSnapshot("q", "token-1234567890123456", "9", List.of("1"), List.of(shop),
                amount, 0, 0, 0, amount, List.of(), 0, Map.of(), Map.of(), "CART", null, List.of(), null);
    }

    private CheckoutQuoteSnapshot buyNowSnapshot(long amount) {
        CheckoutQuoteSnapshot.Item item = new CheckoutQuoteSnapshot.Item(null, "101", "1001", "course", "standard",
                "image", 1, amount, amount, 4, "BASE");
        CheckoutQuoteSnapshot.Shop shop = new CheckoutQuoteSnapshot.Shop("1", "shop", List.of(item), amount,
                0, 0, 0, amount);
        return new CheckoutQuoteSnapshot("q", "token-1234567890123456", "9", List.of(), List.of(shop),
                amount, 0, 0, 0, amount, List.of(), 0, Map.of(), Map.of(), "BUY_NOW", null, List.of(), null);
    }

    private CheckoutQuoteSnapshot twoShopSnapshot() {
        CheckoutQuoteSnapshot.Shop first = new CheckoutQuoteSnapshot.Shop("1", "shop 1", List.of(), 200L, 0, 0, 0, 200L);
        CheckoutQuoteSnapshot.Shop second = new CheckoutQuoteSnapshot.Shop("2", "shop 2", List.of(), 300L, 0, 0, 0, 300L);
        return new CheckoutQuoteSnapshot("q", "token-1234567890123456", "9", List.of("1", "2"),
                List.of(first, second), 500L, 0, 0, 0, 500L, List.of(), 0, Map.of(), Map.of(), "CART", null, List.of(), null);
    }
}
