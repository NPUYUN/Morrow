package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

class ConfiguredTestPaymentAdapterTest {
    @Test
    void pendingAttemptCanBeClosedButUnknownMustRemainUnknown() {
        ConfiguredTestPaymentAdapter adapter = new ConfiguredTestPaymentAdapter();
        ReflectionTestUtils.setField(adapter, "configuredAdapter", "test");
        CheckoutPaymentAttempt attempt = attempt();
        ReflectionTestUtils.setField(adapter, "configuredOutcome", "PENDING");
        assertEquals("CLOSED", adapter.close(attempt).status());
        ReflectionTestUtils.setField(adapter, "configuredOutcome", "UNKNOWN");
        assertEquals("UNKNOWN", adapter.close(attempt).status());
    }

    @Test
    void successIsReturnedOnlyFromServerConfiguredQueryWithExactCnyAmount() {
        ConfiguredTestPaymentAdapter adapter = new ConfiguredTestPaymentAdapter();
        ReflectionTestUtils.setField(adapter, "configuredAdapter", "test");
        ReflectionTestUtils.setField(adapter, "configuredOutcome", "SUCCEEDED");

        PaymentProviderResult result = adapter.query(attempt());

        assertEquals("SUCCEEDED", result.status());
        assertEquals("CNY", result.currency());
        assertEquals(880L, result.amount());
        assertEquals(attempt().getAttemptId().replace("-", ""), result.providerTradeNo());
        assertTrue(result.providerTradeNo().length() <= 36);
    }

    @Test
    void createUsesStableProviderTradeNumberWithinLegacyColumnLimit() {
        ConfiguredTestPaymentAdapter adapter = new ConfiguredTestPaymentAdapter();
        ReflectionTestUtils.setField(adapter, "configuredAdapter", "test");

        PaymentProviderResult result = adapter.create(attempt());

        assertEquals("PENDING", result.status());
        assertEquals(attempt().getAttemptId().replace("-", ""), result.providerTradeNo());
        assertTrue(result.providerTradeNo().length() <= 36);
    }

    @Test
    void explicitAmountRefundNeverReturnsTheWholeAttemptAmount() {
        ConfiguredTestPaymentAdapter adapter = new ConfiguredTestPaymentAdapter();
        ReflectionTestUtils.setField(adapter, "configuredAdapter", "test");
        ReflectionTestUtils.setField(adapter, "configuredRefundOutcome", "SUCCEEDED");
        CheckoutPaymentAttempt attempt = attempt();
        attempt.setPaidFee(880L);

        PaymentProviderResult result = adapter.refund(attempt, "9301", 125L, "CNY");
        PaymentProviderResult queried = adapter.queryRefund(attempt, "9301", 125L, "CNY");

        assertEquals("SUCCEEDED", result.status());
        assertEquals(125L, result.amount());
        assertEquals(125L, queried.amount());
        assertEquals("9301", queried.providerRefundNo());
        assertThrows(IllegalStateException.class, () -> adapter.refund(attempt, "9301", 126L, "CNY"));
    }

    @Test
    void partialRefundQueryDoesNotCreateMissingProviderRefund() {
        ConfiguredTestPaymentAdapter adapter = new ConfiguredTestPaymentAdapter();
        ReflectionTestUtils.setField(adapter, "configuredAdapter", "test");
        ReflectionTestUtils.setField(adapter, "configuredRefundOutcome", "SUCCEEDED");

        PaymentProviderResult result = adapter.queryRefund(attempt(), "9302", 100L, "CNY");

        assertEquals("UNKNOWN", result.status());
        assertNull(result.amount());
    }

    @Test
    void existingUnknownPartialRefundCanConvergeByQueryWhileSuccessfulMoneyRemainsTerminal() {
        ConfiguredTestPaymentAdapter adapter = new ConfiguredTestPaymentAdapter();
        ReflectionTestUtils.setField(adapter, "configuredAdapter", "test");
        ReflectionTestUtils.setField(adapter, "configuredRefundOutcome", "UNKNOWN");
        CheckoutPaymentAttempt attempt = attempt();
        assertEquals("UNKNOWN", adapter.refund(attempt, "9301", 125L, "CNY").status());
        ReflectionTestUtils.setField(adapter, "configuredRefundOutcome", "SUCCEEDED");

        PaymentProviderResult recovered = adapter.queryRefund(attempt, "9301", 125L, "CNY");

        assertEquals("SUCCEEDED", recovered.status());
        assertEquals(125L, recovered.amount());
        assertEquals("9301", recovered.providerRefundNo());
        ReflectionTestUtils.setField(adapter, "configuredRefundOutcome", "FAILED");
        assertEquals("SUCCEEDED", adapter.queryRefund(attempt, "9301", 125L, "CNY").status());
    }

    @Test
    void failedPartialRefundRequiresExplicitSameIdRetryInsteadOfQueryDispatch() {
        ConfiguredTestPaymentAdapter adapter = new ConfiguredTestPaymentAdapter();
        ReflectionTestUtils.setField(adapter, "configuredAdapter", "test");
        ReflectionTestUtils.setField(adapter, "configuredRefundOutcome", "FAILED");
        CheckoutPaymentAttempt attempt = attempt();
        assertEquals("FAILED", adapter.refund(attempt, "9301", 125L, "CNY").status());
        ReflectionTestUtils.setField(adapter, "configuredRefundOutcome", "SUCCEEDED");

        assertEquals("FAILED", adapter.queryRefund(attempt, "9301", 125L, "CNY").status());
        assertEquals("SUCCEEDED", adapter.refund(attempt, "9301", 125L, "CNY").status());
    }

    @Test
    void explicitRetryOutcomeKeepsTheFirstFailureUntilAnActualSameIdRetry() {
        ConfiguredTestPaymentAdapter adapter = new ConfiguredTestPaymentAdapter();
        ReflectionTestUtils.setField(adapter, "configuredAdapter", "test");
        ReflectionTestUtils.setField(adapter, "configuredRefundOutcome", "FAILED");
        ReflectionTestUtils.setField(adapter, "configuredRefundRetryOutcome", "SUCCEEDED");
        CheckoutPaymentAttempt attempt = attempt();
        assertEquals("FAILED", adapter.refund(attempt, "9303", 125L, "CNY").status());
        assertEquals("FAILED", adapter.queryRefund(attempt, "9303", 125L, "CNY").status());
        PaymentProviderResult retried = adapter.refund(attempt, "9303", 125L, "CNY");
        assertEquals("SUCCEEDED", retried.status());
        assertEquals("9303", retried.providerRefundNo());
        assertEquals(125L, retried.amount());
        assertEquals("SUCCEEDED", adapter.refund(attempt, "9303", 125L, "CNY").status());
        assertEquals("SUCCEEDED", adapter.queryRefund(attempt, "9303", 125L, "CNY").status());
    }

    @Test
    void explicitRetryOutcomeCannotCreateAnUnknownOrMissingProviderRefund() {
        ConfiguredTestPaymentAdapter adapter = new ConfiguredTestPaymentAdapter();
        ReflectionTestUtils.setField(adapter, "configuredAdapter", "test");
        ReflectionTestUtils.setField(adapter, "configuredRefundOutcome", "UNKNOWN");
        ReflectionTestUtils.setField(adapter, "configuredRefundRetryOutcome", "SUCCEEDED");
        CheckoutPaymentAttempt attempt = attempt();
        assertEquals("UNKNOWN", adapter.queryRefund(attempt, "9304", 125L, "CNY").status());
        assertEquals("UNKNOWN", adapter.refund(attempt, "9304", 125L, "CNY").status());
        assertEquals("UNKNOWN", adapter.refund(attempt, "9304", 125L, "CNY").status());
        assertEquals("UNKNOWN", adapter.queryRefund(attempt, "9304", 125L, "CNY").status());
        ReflectionTestUtils.setField(adapter, "configuredAdapter", "disabled");
        assertThrows(IllegalStateException.class, () -> adapter.refund(attempt, "9304", 125L, "CNY"));
    }

    private CheckoutPaymentAttempt attempt() {
        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId("5f22a023-4a30-4860-9213-68af2b1dda10");
        attempt.setPayableFee(880L);
        attempt.setPaidFee(880L);
        return attempt;
    }
}
