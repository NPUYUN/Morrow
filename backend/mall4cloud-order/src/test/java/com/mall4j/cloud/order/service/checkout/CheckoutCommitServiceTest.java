package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.CheckoutQuoteEntity;
import com.mall4j.cloud.order.service.OrderAddrService;
import com.mall4j.cloud.order.service.OrderService;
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
    @Mock private CheckoutQuoteFactory quoteFactory;
    @Mock private CheckoutPricingService pricingService;
    @Mock private OrderService orderService;
    @Mock private OrderAddrService orderAddrService;
    @Mock private UserAddrFeignClient userAddrFeignClient;
    @Mock private ObjectMapper objectMapper;
    @InjectMocks private CheckoutCommitService service;

    @Test
    void expiredQuoteDoesNotReachOrderSubmission() {
        CheckoutQuoteEntity quote = quote(Instant.now().minusSeconds(1).toEpochMilli());
        when(checkoutMapper.getQuote("q", 7L)).thenReturn(quote);

        CheckoutException error = assertThrows(CheckoutException.class, () -> service.commit(7L, "q", "token-1234567890123456"));

        assertEquals("QUOTE_EXPIRED", error.getReason());
        verifyNoInteractions(orderService, pricingService);
        verify(checkoutMapper, never()).insertPaymentGroup(any());
    }

    @Test
    void changedPriceReturnsBeforeAnyChildOrderIsCreated() {
        CheckoutQuoteEntity quote = quote(Instant.now().plusSeconds(60).toEpochMilli());
        CheckoutQuoteSnapshot stored = snapshot(500L);
        CheckoutQuoteSnapshot current = snapshot(550L);
        when(checkoutMapper.getQuote("q", 7L)).thenReturn(quote);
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
        when(checkoutMapper.getQuote("q", 7L)).thenReturn(quote);
        when(quoteFactory.readRequest("request")).thenReturn(new CheckoutQuoteRequest());
        when(quoteFactory.readSnapshot("snapshot")).thenReturn(same);
        when(pricingService.price(eq(7L), any(CheckoutQuoteRequest.class), eq("q"), eq("token-1234567890123456")))
                .thenReturn(new CheckoutPricingResult(same, null));
        when(checkoutMapper.markQuoteSubmitted("q", 7L)).thenReturn(1);
        when(orderService.submit(7L, null)).thenThrow(new IllegalStateException("one shop failed validation"));

        assertThrows(IllegalStateException.class, () -> service.commit(7L, "q", "token-1234567890123456"));

        verify(checkoutMapper, never()).insertPaymentGroup(any());
        verify(checkoutMapper, never()).insertPaymentGroupOrders(anyString(), anyList());
    }

    @Test
    void successfulTwoShopSubmitCreatesOneSharedPaymentGroup() throws Exception {
        CheckoutQuoteEntity quote = quote(Instant.now().plusSeconds(60).toEpochMilli());
        CheckoutQuoteSnapshot twoShopSnapshot = twoShopSnapshot();
        when(checkoutMapper.getQuote("q", 7L)).thenReturn(quote);
        when(quoteFactory.readRequest("request")).thenReturn(new CheckoutQuoteRequest());
        when(quoteFactory.readSnapshot("snapshot")).thenReturn(twoShopSnapshot);
        when(pricingService.price(eq(7L), any(CheckoutQuoteRequest.class), eq("q"), eq("token-1234567890123456")))
                .thenReturn(new CheckoutPricingResult(twoShopSnapshot, null));
        when(checkoutMapper.markQuoteSubmitted("q", 7L)).thenReturn(1);
        when(orderService.submit(7L, null)).thenReturn(List.of(101L, 202L));
        when(objectMapper.writeValueAsString(any())).thenReturn("result-json");
        when(checkoutMapper.completeSubmission(7L, "token-1234567890123456", "result-json")).thenReturn(1);

        var result = service.commit(7L, "q", "token-1234567890123456");

        assertEquals(2, result.orders().size());
        assertEquals(500L, result.payableFee());
        ArgumentCaptor<com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO> group =
                ArgumentCaptor.forClass(com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO.class);
        verify(checkoutMapper).insertPaymentGroup(group.capture());
        assertEquals(500L, group.getValue().getPayableFee());
        verify(checkoutMapper).insertPaymentGroupOrders(eq(group.getValue().getPaymentGroupId()), eq(List.of(101L, 202L)));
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

    private CheckoutQuoteSnapshot twoShopSnapshot() {
        CheckoutQuoteSnapshot.Shop first = new CheckoutQuoteSnapshot.Shop("1", "shop 1", List.of(), 200L, 0, 0, 0, 200L);
        CheckoutQuoteSnapshot.Shop second = new CheckoutQuoteSnapshot.Shop("2", "shop 2", List.of(), 300L, 0, 0, 0, 300L);
        return new CheckoutQuoteSnapshot("q", "token-1234567890123456", "9", List.of("1", "2"),
                List.of(first, second), 500L, 0, 0, 0, 500L, List.of(), 0, Map.of(), Map.of(), "CART", null, List.of(), null);
    }
}
