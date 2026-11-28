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
        assertNotNull(result.providerTradeNo());
    }

    private CheckoutPaymentAttempt attempt() {
        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId("attempt-1");
        attempt.setPayableFee(880L);
        return attempt;
    }
}
