package com.mall4j.cloud.payment.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.payment.mapper.AftersaleRefundMapper;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.AftersaleRefund;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AftersaleRefundLedgerTest {
    @Mock private AftersaleRefundMapper mapper;
    @Mock private CheckoutPaymentAttemptMapper attemptMapper;
    @Mock private ObjectMapper objectMapper;
    @Mock private ApplicationEventPublisher events;
    @InjectMocks private AftersaleRefundLedger ledger;

    @Test
    void rejectsWhenExistingExceptionalOrOrdinaryReservationsWouldExceedActualReceipt() {
        AftersaleRefund candidate = candidate(250L, 1000L);
        when(attemptMapper.lockByIdInternal("attempt-1")).thenReturn(paidAttempt());
        when(mapper.getByBusinessKey("aftersale:9201")).thenReturn(null);
        when(mapper.sumReservedByAttempt("attempt-1")).thenReturn(900L);
        when(mapper.sumReservedByOrder("attempt-1", 9001L)).thenReturn(0L);

        CheckoutPaymentException error = assertThrows(CheckoutPaymentException.class, () -> ledger.reserve(candidate));

        assertEquals("REFUND_EXCEEDS_PAID", error.getReason());
        verify(mapper, never()).insert(any());
    }

    @Test
    void rejectsReusingOneChildOrdersCapacityForASecondPartialRefund() {
        AftersaleRefund candidate = candidate(250L, 1000L);
        when(attemptMapper.lockByIdInternal("attempt-1")).thenReturn(paidAttempt());
        when(mapper.getByBusinessKey("aftersale:9201")).thenReturn(null);
        when(mapper.sumReservedByAttempt("attempt-1")).thenReturn(500L);
        when(mapper.sumReservedByOrder("attempt-1", 9001L)).thenReturn(900L);

        assertThrows(CheckoutPaymentException.class, () -> ledger.reserve(candidate));
        verify(mapper, never()).insert(any());
    }

    @Test
    void successfulRefundIsTerminalAndCannotBeOverwrittenByLateFailure() {
        AftersaleRefund succeeded = candidate(250L, 1000L);
        succeeded.setStatus("SUCCEEDED");
        succeeded.setVersion(2L);
        when(mapper.lockByRefundId("9301")).thenReturn(succeeded);

        AftersaleRefund actual = ledger.transition("9301", "FAILED", "provider-refund", "late failure", false);

        assertSame(succeeded, actual);
        verify(mapper, never()).updateStatus(any(), any(), any(), any(), any());
        verify(mapper, never()).insertOutbox(any());
    }

    @Test
    void failedRefundRetryRejectsAnyExistingOverAllocationUnderThePaymentAttemptLock() {
        AftersaleRefund failed = candidate(250L, 1000L);
        failed.setStatus("FAILED");
        failed.setVersion(3L);
        when(mapper.getByRefundId("9301")).thenReturn(failed);
        when(attemptMapper.lockByIdInternal("attempt-1")).thenReturn(paidAttempt());
        when(mapper.lockByRefundId("9301")).thenReturn(failed);
        when(mapper.sumReservedByAttempt("attempt-1")).thenReturn(1100L);
        when(mapper.sumReservedByOrder("attempt-1", 9001L)).thenReturn(250L);

        CheckoutPaymentException error = assertThrows(CheckoutPaymentException.class,
                () -> ledger.markRetrying("9301", 3L));

        assertEquals("REFUND_EXCEEDS_PAID", error.getReason());
        verify(attemptMapper).lockByIdInternal("attempt-1");
        verify(mapper, never()).updateStatus(any(), any(), any(), any(), any());
        verify(mapper, never()).insertOutbox(any());
    }

    @Test
    void failedRefundRetryUsesItsExistingReservationWithoutCountingItTwice() throws Exception {
        AftersaleRefund failed = candidate(250L, 1000L);
        failed.setStatus("FAILED"); failed.setVersion(3L); failed.setProviderRefundId("provider-refund");
        AftersaleRefund processing = candidate(250L, 1000L);
        processing.setStatus("PROCESSING"); processing.setVersion(4L);
        when(mapper.getByRefundId("9301")).thenReturn(failed, processing);
        when(attemptMapper.lockByIdInternal("attempt-1")).thenReturn(paidAttempt());
        when(mapper.lockByRefundId("9301")).thenReturn(failed);
        when(mapper.sumReservedByAttempt("attempt-1")).thenReturn(1000L);
        when(mapper.sumReservedByOrder("attempt-1", 9001L)).thenReturn(1000L);
        when(mapper.updateStatus("9301", 3L, "PROCESSING", "provider-refund", null)).thenReturn(1);
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");
        when(mapper.insertOutbox(any())).thenReturn(1);

        assertSame(processing, ledger.markRetrying("9301", 3L));
        verify(mapper).insertOutbox(any());
        verify(events).publishEvent(new AftersaleRefundLedger.ResultReady());
    }

    @Test
    void concurrentProviderEvidenceCannotReplaceThePersistedOriginalProviderRefundId() {
        AftersaleRefund processing = candidate(250L, 1000L);
        processing.setStatus("PROCESSING"); processing.setProviderRefundId("original-provider-refund");
        when(mapper.lockByRefundId("9301")).thenReturn(processing);

        CheckoutPaymentException error = assertThrows(CheckoutPaymentException.class,
                () -> ledger.transition("9301", "SUCCEEDED", "another-provider-refund", null, false));

        assertEquals("CALLBACK_AMOUNT_MISMATCH", error.getReason());
        verify(mapper, never()).updateStatus(any(), any(), any(), any(), any());
    }

    @Test
    void missingOutboxInsertRejectsTheStatusTransactionInsteadOfLosingTheResultNotification() throws Exception {
        AftersaleRefund processing = candidate(250L, 1000L);
        processing.setStatus("PROCESSING");
        AftersaleRefund succeeded = candidate(250L, 1000L);
        succeeded.setStatus("SUCCEEDED"); succeeded.setVersion(2L);
        when(mapper.lockByRefundId("9301")).thenReturn(processing);
        when(mapper.updateStatus("9301", 1L, "SUCCEEDED", "provider-refund", null)).thenReturn(1);
        when(mapper.getByRefundId("9301")).thenReturn(succeeded);
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");
        when(mapper.insertOutbox(any())).thenReturn(0);

        CheckoutPaymentException error = assertThrows(CheckoutPaymentException.class,
                () -> ledger.transition("9301", "SUCCEEDED", "provider-refund", null, false));

        assertEquals("PAYMENT_IN_PROGRESS", error.getReason());
    }

    private AftersaleRefund candidate(long amount, long childPaid) {
        AftersaleRefund candidate = new AftersaleRefund();
        candidate.setRefundId("9301"); candidate.setAuthorizationId("auth-1");
        candidate.setBusinessKey("aftersale:9201"); candidate.setAttemptId("attempt-1");
        candidate.setPaymentGroupId("group-1"); candidate.setUserId(7001L); candidate.setShopId(3001L);
        candidate.setOrderId(9001L); candidate.setOrderPayableFee(childPaid); candidate.setAmountFee(amount);
        candidate.setCurrency("CNY"); candidate.setAuthorizationDigest("a".repeat(64));
        candidate.setPureCashOnly(true); candidate.setVersion(1L);
        return candidate;
    }

    private CheckoutPaymentAttempt paidAttempt() {
        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId("attempt-1"); attempt.setPaymentGroupId("group-1"); attempt.setUserId(7001L);
        attempt.setStatus("SUCCEEDED"); attempt.setCurrency("CNY"); attempt.setPaidFee(1000L); attempt.setPayableFee(1000L);
        return attempt;
    }
}
