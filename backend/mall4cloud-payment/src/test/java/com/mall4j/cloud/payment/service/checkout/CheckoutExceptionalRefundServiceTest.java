package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.model.CheckoutRefundIntent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CheckoutExceptionalRefundServiceTest {
    @Mock private CheckoutRefundIntentLedger ledger;
    @Mock private PaymentAdapter paymentAdapter;
    @InjectMocks private CheckoutExceptionalRefundService service;

    @Test
    void returnsTheConcurrentSuccessfulLedgerInsteadOfPublishingAStaleProviderUnknown() {
        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        CheckoutRefundIntent intent = new CheckoutRefundIntent();
        intent.setRefundId("123");
        intent.setStatus("PROCESSING");
        CheckoutRefundIntent success = new CheckoutRefundIntent();
        success.setStatus("SUCCEEDED");
        PaymentProviderResult unknown = new PaymentProviderResult("UNKNOWN", null, null, null, null, "timeout");
        when(ledger.ensure(attempt)).thenReturn(intent);
        when(paymentAdapter.queryRefund(attempt, "123")).thenReturn(unknown);
        when(paymentAdapter.refund(attempt, "123")).thenReturn(unknown);
        when(ledger.update(any(), eq("UNKNOWN"), isNull(), eq("timeout"))).thenReturn(success);

        assertSame(success, service.refundLatePayment(attempt));
    }
}
