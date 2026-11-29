package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.CheckoutRefundIntent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CheckoutRefundIntentLedgerTest {
    @Mock private CheckoutPaymentAttemptMapper mapper;
    @InjectMocks private CheckoutRefundIntentLedger ledger;

    @Test
    void returnsSuccessfulStoredResultWhenAConcurrentUnknownWriteLosesTheTerminalGuard() {
        CheckoutRefundIntent stale = new CheckoutRefundIntent();
        stale.setRefundId("123");
        stale.setAttemptId("attempt");
        stale.setStatus("PROCESSING");
        CheckoutRefundIntent success = new CheckoutRefundIntent();
        success.setRefundId("123");
        success.setStatus("SUCCEEDED");
        when(mapper.updateRefundResult("123", "UNKNOWN", null, "timeout")).thenReturn(0);
        when(mapper.getRefundByAttempt("attempt")).thenReturn(success);

        assertSame(success, ledger.update(stale, "UNKNOWN", null, "timeout"));
    }
}
