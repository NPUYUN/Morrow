package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.mapper.AftersaleRefundMapper;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.model.CheckoutRefundIntent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CheckoutRefundIntentLedgerTest {
    @Mock private CheckoutPaymentAttemptMapper mapper;
    @Mock private AftersaleRefundMapper aftersaleRefundMapper;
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

    @Test
    void latePaymentFullRefundCannotOverlapAnExistingOrdinaryPartialReservation() {
        CheckoutPaymentAttempt requested = paidAttempt();
        when(mapper.lockByIdInternal("attempt")).thenReturn(paidAttempt());
        when(mapper.getRefundByAttempt("attempt")).thenReturn(null);
        when(aftersaleRefundMapper.sumReservedByAttempt("attempt")).thenReturn(120L);

        CheckoutPaymentException error = assertThrows(CheckoutPaymentException.class, () -> ledger.ensure(requested));

        assertEquals("PAYMENT_RESULT_CONFLICT", error.getReason());
        verify(mapper, never()).insertRefundIgnore(org.mockito.ArgumentMatchers.any());
    }

    private CheckoutPaymentAttempt paidAttempt() {
        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId("attempt"); attempt.setPaymentGroupId("group"); attempt.setUserId(7L);
        attempt.setStatus("SUCCEEDED"); attempt.setCurrency("CNY");
        attempt.setPaidFee(880L); attempt.setPayableFee(880L);
        return attempt;
    }
}
