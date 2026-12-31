package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.CheckoutQuoteEntity;
import com.mall4j.cloud.order.model.CheckoutSubmissionEntity;
import com.mall4j.cloud.order.dto.app.BuyNowQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.vo.app.CheckoutQuoteVO;
import com.mall4j.cloud.order.vo.app.CheckoutSubmitVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutServiceTest {
    private static final String KEY = "0123456789abcdef0123456789abcdef";
    @Mock private ReplacementRecoveryJournal replacementRecovery;
    @Mock private CheckoutMapper checkoutMapper;
    @Mock private CheckoutQuoteFactory quoteFactory;
    @Mock private CheckoutCommitService commitService;
    @Mock private ObjectMapper objectMapper;
    @InjectMocks private CheckoutService service;

    @Test
    void completedSameKeyIsRecoveredBeforeReadingAnExpiredOrDeletedQuote() throws Exception {
        CheckoutSubmissionEntity existing = new CheckoutSubmissionEntity();
        existing.setUserId(7L);
        existing.setIdempotencyKey(KEY);
        existing.setRequestDigest(digest("q1"));
        existing.setQuoteId("q1");
        existing.setStatus("COMPLETED");
        existing.setResultJson("original");
        CheckoutSubmitVO result = new CheckoutSubmitVO("trade", "group", java.util.List.of(), 500L,
                java.time.Instant.parse("2026-11-28T10:00:00Z"), "UNPAID");
        when(checkoutMapper.getSubmission(7L, KEY)).thenReturn(existing);
        when(objectMapper.readValue("original", CheckoutSubmitVO.class)).thenReturn(result);

        CheckoutSubmitVO replay = service.submit(7L, "q1", KEY);

        assertSame(result, replay);
        verify(checkoutMapper, never()).getQuote(anyString(), anyLong());
        verify(checkoutMapper, never()).insertSubmissionIgnore(any());
        verify(commitService, never()).commit(anyLong(), anyString(), anyString());
    }

    @Test
    void frontendRandomUuidIsAcceptedWithoutMatchingServerSubmitToken() {
        String uuid = "51bcb39b-c4b8-4ad0-9c2e-543016c851a2";
        CheckoutQuoteEntity quote = quote("q2", "different-submit-token-0123456789");
        CheckoutSubmitVO result = new CheckoutSubmitVO("trade", "group", java.util.List.of(), 500L,
                java.time.Instant.parse("2026-11-28T10:00:00Z"), "UNPAID");
        when(checkoutMapper.getSubmission(7L, uuid)).thenReturn(null);
        when(checkoutMapper.getQuote("q2", 7L)).thenReturn(quote);
        when(checkoutMapper.getSubmissionByQuote(7L, "q2")).thenReturn(null);
        when(checkoutMapper.insertSubmissionIgnore(any())).thenReturn(1);
        when(commitService.commit(7L, "q2", uuid)).thenReturn(result);

        CheckoutSubmitVO submitted = service.submit(7L, "q2", uuid);

        assertSame(result, submitted);
        verify(commitService).commit(7L, "q2", uuid);
    }

    @Test
    void sameKeyWithDifferentQuoteIsRejectedBeforeLoadingTheNewQuote() throws Exception {
        CheckoutSubmissionEntity existing = new CheckoutSubmissionEntity();
        existing.setRequestDigest(digest("q1"));
        existing.setQuoteId("q1");
        existing.setStatus("COMPLETED");
        when(checkoutMapper.getSubmission(7L, KEY)).thenReturn(existing);

        CheckoutException error = assertThrows(CheckoutException.class, () -> service.submit(7L, "q2", KEY));

        assertEquals("IDEMPOTENCY_CONFLICT", error.getReason());
        verify(checkoutMapper, never()).getQuote(anyString(), anyLong());
    }

    @Test
    void sameQuoteCannotBeSubmittedWithASecondKey() {
        String uuid = "51bcb39b-c4b8-4ad0-9c2e-543016c851a2";
        CheckoutSubmissionEntity existing = new CheckoutSubmissionEntity();
        existing.setRequestDigest(digestUnchecked("q1"));
        existing.setQuoteId("q1");
        existing.setIdempotencyKey(KEY);
        existing.setStatus("COMPLETED");
        when(checkoutMapper.getSubmission(7L, uuid)).thenReturn(null);
        var originalQuote = quote("q1", "legacy-submit-token-123456789");
        when(checkoutMapper.getQuote("q1", 7L)).thenReturn(originalQuote);
        when(checkoutMapper.getSubmissionByQuote(7L, "q1")).thenReturn(existing);

        CheckoutException error = assertThrows(CheckoutException.class, () -> service.submit(7L, "q1", uuid));

        assertEquals("IDEMPOTENCY_CONFLICT", error.getReason());
        verify(checkoutMapper, never()).insertSubmissionIgnore(any());
        verify(commitService, never()).commit(anyLong(), anyString(), anyString());
    }

    @Test
    void processingRequestCanResumeUsingTheSameKeyAfterATransientFailure() {
        CheckoutSubmissionEntity processing = new CheckoutSubmissionEntity();
        processing.setRequestDigest(digestUnchecked("q1"));
        processing.setQuoteId("q1");
        processing.setStatus("PROCESSING");
        CheckoutQuoteEntity quote = quote("q1", "legacy-submit-token-123456789");
        CheckoutSubmitVO result = new CheckoutSubmitVO("trade", "group", java.util.List.of(), 500L,
                java.time.Instant.parse("2026-11-28T10:00:00Z"), "UNPAID");
        when(checkoutMapper.getSubmission(7L, KEY)).thenReturn(processing);
        when(checkoutMapper.getQuote("q1", 7L)).thenReturn(quote);
        when(commitService.commit(7L, "q1", KEY)).thenReturn(result);

        assertSame(result, service.submit(7L, "q1", KEY));
        verify(checkoutMapper, never()).insertSubmissionIgnore(any());
    }

    @Test
    void priceChangedBuyNowRefreshesUsingThePersistedBuyNowSource() throws Exception {
        CheckoutQuoteEntity quote = quote("q-buy-now", "submit-token");
        quote.setRequestJson("buy-now-request");
        quote.setSnapshotJson("buy-now-snapshot");
        CheckoutException changed = new CheckoutException("PRICE_CHANGED", "商品价格变化");
        CheckoutQuoteVO latest = new CheckoutQuoteVO("q-latest", java.time.Instant.now(), java.time.Instant.now().plusSeconds(300),
                java.time.Instant.now(), java.util.List.of(), 100L, 0, 0, 0, 100L, java.util.List.of(), 0, 0,
                java.util.List.of(), null);
        when(checkoutMapper.getSubmission(7L, KEY)).thenReturn(null);
        when(checkoutMapper.getQuote("q-buy-now", 7L)).thenReturn(quote);
        when(checkoutMapper.getSubmissionByQuote(7L, "q-buy-now")).thenReturn(null);
        when(checkoutMapper.insertSubmissionIgnore(any())).thenReturn(1);
        when(commitService.commit(7L, "q-buy-now", KEY)).thenThrow(changed);
        when(quoteFactory.readSnapshot("buy-now-snapshot")).thenReturn(buyNowSnapshot("q-buy-now"));
        when(quoteFactory.readBuyNowRequest("buy-now-request")).thenReturn(new BuyNowQuoteRequest());
        when(quoteFactory.createBuyNow(eq(7L), any(BuyNowQuoteRequest.class))).thenReturn(latest);
        when(objectMapper.writeValueAsString(any())).thenReturn("stored-failure");

        CheckoutException result = assertThrows(CheckoutException.class,
                () -> service.submit(7L, "q-buy-now", KEY));

        assertEquals("PRICE_CHANGED", result.getReason());
        assertSame(latest, result.getData().latestQuote());
        verify(quoteFactory).createBuyNow(eq(7L), any(BuyNowQuoteRequest.class));
        verify(quoteFactory, never()).readRequest(anyString());
        verify(quoteFactory, never()).create(eq(7L), any(CheckoutQuoteRequest.class));
    }

    @Test
    void wrappedQuoteExpiryDefinitivelyFailsAnExistingProcessingClaim() throws Exception {
        CheckoutQuoteEntity quote = prepareProcessingClaim();
        quote.setExpiresAtEpochMs(java.time.Instant.now().minusSeconds(1).toEpochMilli());
        quote.setRequestJson("buy-now-request"); quote.setSnapshotJson("buy-now-snapshot");
        CheckoutException expired = new CheckoutException("QUOTE_EXPIRED", "报价已过期");
        when(commitService.commit(7L, "q1", KEY)).thenThrow(new RuntimeException("try to proceed invocation error",
                new java.lang.reflect.UndeclaredThrowableException(expired)));
        when(quoteFactory.readSnapshot("buy-now-snapshot")).thenReturn(buyNowSnapshot("q1"));
        when(quoteFactory.readBuyNowRequest("buy-now-request")).thenReturn(new BuyNowQuoteRequest());
        when(quoteFactory.createBuyNow(eq(7L), any())).thenThrow(new CheckoutException("PRODUCT_UNAVAILABLE", "商品已不可售"));
        when(objectMapper.writeValueAsString(any())).thenReturn("stored-expiry");

        CheckoutException result = assertThrows(CheckoutException.class, () -> service.submit(7L, "q1", KEY));

        assertEquals("QUOTE_EXPIRED", result.getReason());
        verify(checkoutMapper).failSubmission(7L, KEY, "stored-expiry");
        verify(checkoutMapper, never()).insertSubmissionIgnore(any());
    }

    @Test
    void wrappedNondefinitiveCheckoutFailureKeepsProcessingForSameKeyRecovery() {
        prepareProcessingClaim();
        when(commitService.commit(7L, "q1", KEY)).thenThrow(new RuntimeException("try to proceed invocation error",
                new CheckoutException("CHECKOUT_INTERNAL_ERROR", "提交结果待核验")));

        CheckoutException result = assertThrows(CheckoutException.class, () -> service.submit(7L, "q1", KEY));

        assertEquals("REQUEST_IN_PROGRESS", result.getReason());
        verify(checkoutMapper, never()).failSubmission(anyLong(), anyString(), anyString());
        verify(quoteFactory).readSnapshot("snapshot");
        verifyNoMoreInteractions(quoteFactory);
        verifyNoInteractions(objectMapper);
    }

    @Test
    void wrappedStockRejectionDefinitivelyFailsTheOriginalProcessingClaim() throws Exception {
        prepareProcessingClaim();
        var rejection = new CheckoutException("OUT_OF_STOCK", "商品可售库存不足，请重新确认");
        when(commitService.commit(7L, "q1", KEY)).thenThrow(new RuntimeException("try to proceed invocation error",
                new java.lang.reflect.UndeclaredThrowableException(rejection)));
        when(objectMapper.writeValueAsString(any())).thenReturn("stored-stock-rejection");

        CheckoutException result = assertThrows(CheckoutException.class, () -> service.submit(7L, "q1", KEY));

        assertSame(rejection, result);
        assertEquals("OUT_OF_STOCK", result.getReason());
        verify(checkoutMapper).failSubmission(7L, KEY, "stored-stock-rejection");
        verify(checkoutMapper, never()).insertSubmissionIgnore(any());
        verify(commitService, times(1)).commit(7L, "q1", KEY);
    }

    @Test
    void aStockMessageWithoutAnAuthoritativeCodeRemainsUnknown() {
        prepareProcessingClaim();
        when(commitService.commit(7L, "q1", KEY)).thenThrow(new RuntimeException("try to proceed invocation error",
                new com.mall4j.cloud.common.exception.Mall4cloudException("not stock")));

        CheckoutException result = assertThrows(CheckoutException.class, () -> service.submit(7L, "q1", KEY));

        assertEquals("REQUEST_IN_PROGRESS", result.getReason());
        verify(checkoutMapper, never()).failSubmission(anyLong(), anyString(), anyString());
        verify(checkoutMapper, never()).insertSubmissionIgnore(any());
        verify(commitService, times(1)).commit(7L, "q1", KEY);
    }

    @Test
    void infrastructureFailureWithAnOlderBusinessCauseIsNotDefinitive() {
        prepareProcessingClaim();
        when(commitService.commit(7L, "q1", KEY)).thenThrow(new IllegalStateException("connection outcome unknown",
                new CheckoutException("QUOTE_EXPIRED", "older rejection")));

        CheckoutException result = assertThrows(CheckoutException.class, () -> service.submit(7L, "q1", KEY));

        assertEquals("REQUEST_IN_PROGRESS", result.getReason());
        verify(checkoutMapper, never()).failSubmission(anyLong(), anyString(), anyString());
    }

    @Test
    void completedResultWinsOverAWrappedDefinitiveRejection() throws Exception {
        CheckoutQuoteEntity quote = quote("q1", "token");
        CheckoutSubmissionEntity processing = new CheckoutSubmissionEntity();
        processing.setRequestDigest(digestUnchecked("q1")); processing.setQuoteId("q1"); processing.setStatus("PROCESSING");
        CheckoutSubmissionEntity completed = new CheckoutSubmissionEntity(); completed.setStatus("COMPLETED"); completed.setResultJson("saved");
        CheckoutSubmitVO original = new CheckoutSubmitVO("trade", "group", java.util.List.of(), 500L,
                java.time.Instant.now(), "UNPAID");
        when(checkoutMapper.getSubmission(7L, KEY)).thenReturn(processing, completed);
        when(checkoutMapper.getQuote("q1", 7L)).thenReturn(quote);
        when(commitService.commit(7L, "q1", KEY)).thenThrow(new RuntimeException(new CheckoutException("QUOTE_EXPIRED", "报价已过期")));
        when(objectMapper.readValue("saved", CheckoutSubmitVO.class)).thenReturn(original);

        assertSame(original, service.submit(7L, "q1", KEY));
        verify(checkoutMapper, never()).failSubmission(anyLong(), anyString(), anyString());
    }

    private CheckoutQuoteEntity prepareProcessingClaim() {
        CheckoutSubmissionEntity processing = new CheckoutSubmissionEntity();
        processing.setRequestDigest(digestUnchecked("q1")); processing.setQuoteId("q1"); processing.setStatus("PROCESSING");
        CheckoutQuoteEntity quote = quote("q1", "legacy-submit-token");
        when(checkoutMapper.getSubmission(7L, KEY)).thenReturn(processing);
        when(checkoutMapper.getQuote("q1", 7L)).thenReturn(quote);
        return quote;
    }

    private String digestUnchecked(String quoteId) {
        try { return digest(quoteId); }
        catch (Exception ex) { throw new AssertionError(ex); }
    }

    private CheckoutQuoteEntity quote(String quoteId, String token) {
        CheckoutQuoteEntity quote = new CheckoutQuoteEntity();
        quote.setQuoteId(quoteId);
        quote.setUserId(7L);
        quote.setSubmitToken(token);
        quote.setSnapshotJson("snapshot");
        lenient().when(quoteFactory.readSnapshot("snapshot")).thenReturn(buyNowSnapshot(quoteId));
        return quote;
    }

    private CheckoutQuoteSnapshot buyNowSnapshot(String quoteId) {
        CheckoutQuoteSnapshot.Item item = new CheckoutQuoteSnapshot.Item(null, "101", "1001", "course", "standard",
                "image", 1, 100L, 100L, 3, "BASE");
        CheckoutQuoteSnapshot.Shop shop = new CheckoutQuoteSnapshot.Shop("2", "shop", java.util.List.of(item),
                100L, 0, 0, 0, 100L);
        return new CheckoutQuoteSnapshot(quoteId, "submit-token", "9", java.util.List.of(), java.util.List.of(shop),
                100L, 0, 0, 0, 100L, java.util.List.of(), 0, java.util.Map.of(), java.util.Map.of(),
                "BUY_NOW", null, java.util.List.of(), null);
    }

    private String digest(String quoteId) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(("POST\n/mall4cloud_order/a/checkout/submit\n{\"quoteId\":\"" + quoteId + "\"}")
                        .getBytes(StandardCharsets.UTF_8)));
    }
}
