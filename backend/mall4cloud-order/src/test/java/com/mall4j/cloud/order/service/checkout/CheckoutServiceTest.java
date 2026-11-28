package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.CheckoutQuoteEntity;
import com.mall4j.cloud.order.model.CheckoutSubmissionEntity;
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
    @Mock private CheckoutMapper checkoutMapper;
    @Mock private CheckoutQuoteFactory quoteFactory;
    @Mock private CheckoutCommitService commitService;
    @Mock private ObjectMapper objectMapper;
    @InjectMocks private CheckoutService service;

    @Test
    void completedSameKeyReturnsTheOriginalResultWithoutResubmitting() throws Exception {
        CheckoutQuoteEntity quote = quote("q1", KEY);
        CheckoutSubmissionEntity existing = new CheckoutSubmissionEntity();
        existing.setUserId(7L);
        existing.setIdempotencyKey(KEY);
        existing.setRequestDigest(digest("q1"));
        existing.setQuoteId("q1");
        existing.setStatus("COMPLETED");
        existing.setResultJson("original");
        CheckoutSubmitVO result = new CheckoutSubmitVO("trade", "group", java.util.List.of(), 500L,
                java.time.Instant.parse("2026-11-28T10:00:00Z"), "UNPAID");
        when(checkoutMapper.getQuote("q1", 7L)).thenReturn(quote);
        when(checkoutMapper.insertSubmissionIgnore(any())).thenReturn(0);
        when(checkoutMapper.getSubmission(7L, KEY)).thenReturn(existing);
        when(objectMapper.readValue("original", CheckoutSubmitVO.class)).thenReturn(result);

        CheckoutSubmitVO replay = service.submit(7L, "q1", KEY);

        assertSame(result, replay);
        verify(commitService, never()).commit(anyLong(), anyString(), anyString());
    }

    @Test
    void sameKeyWithDifferentQuoteIsRejectedAsConflict() {
        when(checkoutMapper.getQuote("q2", 7L)).thenReturn(quote("q2", "different-submit-token-0123456789"));

        CheckoutException error = assertThrows(CheckoutException.class, () -> service.submit(7L, "q2", KEY));

        assertEquals("IDEMPOTENCY_CONFLICT", error.getReason());
        verify(checkoutMapper, never()).insertSubmissionIgnore(any());
    }

    private CheckoutQuoteEntity quote(String quoteId, String token) {
        CheckoutQuoteEntity quote = new CheckoutQuoteEntity();
        quote.setQuoteId(quoteId);
        quote.setUserId(7L);
        quote.setSubmitToken(token);
        return quote;
    }

    private String digest(String quoteId) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(quoteId.getBytes(StandardCharsets.UTF_8)));
    }
}
