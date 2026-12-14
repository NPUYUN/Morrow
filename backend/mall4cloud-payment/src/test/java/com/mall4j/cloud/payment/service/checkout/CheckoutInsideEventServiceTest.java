package com.mall4j.cloud.payment.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.payment.dto.NormalizedPaymentEvent;
import com.mall4j.cloud.payment.dto.NormalizedRefundEvent;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.model.CheckoutPaymentEvent;
import com.mall4j.cloud.payment.model.CheckoutRefundIntent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutInsideEventServiceTest {
    @Mock private CheckoutPaymentAttemptMapper mapper;
    @Mock private CheckoutPaymentSettlementService settlementService;
    @Mock private ObjectMapper objectMapper;
    @InjectMocks private CheckoutInsideEventService service;

    @Test
    void sameCompletedEventIsRecoveredWithoutReapplyingSettlement() throws Exception {
        NormalizedPaymentEvent payload = event(100L);
        byte[] payloadJson = new ObjectMapper().findAndRegisterModules().writeValueAsBytes(payload);
        when(objectMapper.writeValueAsBytes(payload)).thenReturn(payloadJson);
        CheckoutPaymentAttempt attempt = attempt();
        CheckoutPaymentEvent stored = stored(payload, "COMPLETED");
        when(mapper.getByIdInternal("attempt_1")).thenReturn(attempt);
        when(mapper.getEventById("event_1")).thenReturn(stored);
        when(mapper.getEventByBusinessKey("PAYMENT", "ALIPAY:provider_1:SUCCEEDED")).thenReturn(stored);
        when(mapper.getEventByKey("PAYMENT", "/mall4cloud_payment/inside/events/payment", "idem_key_1234567890")).thenReturn(stored);

        assertEquals("ACCEPTED", service.payment("idem_key_1234567890", payload).status());
        verify(settlementService, never()).apply(any(), any());
    }

    @Test
    void rejectsMismatchedAmountBeforeWritingEventOrSettling() {
        NormalizedPaymentEvent payload = event(99L);
        when(mapper.getByIdInternal("attempt_1")).thenReturn(attempt());
        CheckoutPaymentException error = assertThrows(CheckoutPaymentException.class,
                () -> service.payment("idem_key_1234567890", payload));
        assertEquals("CALLBACK_AMOUNT_MISMATCH", error.getReason());
        verify(mapper, never()).insertEventIgnore(any());
        verify(settlementService, never()).apply(any(), any());
    }

    @Test
    void oneProviderTransactionCanProgressToSuccessAndReplayTheFinalEvent() throws Exception {
        Map<String, CheckoutPaymentEvent> events = new HashMap<>();
        ObjectMapper json = new ObjectMapper().findAndRegisterModules();
        when(objectMapper.writeValueAsBytes(any())).thenAnswer(call -> json.writeValueAsBytes(call.getArgument(0)));
        when(objectMapper.writeValueAsString(any())).thenReturn("ack");
        when(mapper.getByIdInternal("attempt_1")).thenReturn(attempt());
        when(mapper.insertEventIgnore(any())).thenAnswer(call -> {
            CheckoutPaymentEvent event = call.getArgument(0);
            events.putIfAbsent(event.getEventId(), event);
            return 1;
        });
        when(mapper.getEventById(anyString())).thenAnswer(call -> events.get(call.getArgument(0)));
        when(mapper.getEventByBusinessKey(anyString(), anyString())).thenAnswer(call -> events.values().stream()
                .filter(event -> event.getEventType().equals(call.getArgument(0))
                        && event.getBusinessKey().equals(call.getArgument(1))).findFirst().orElse(null));
        when(mapper.getEventByKey(anyString(), anyString(), anyString())).thenAnswer(call -> events.values().stream()
                .filter(event -> event.getEventType().equals(call.getArgument(0))
                        && event.getOperationPath().equals(call.getArgument(1))
                        && event.getIdempotencyKey().equals(call.getArgument(2))).findFirst().orElse(null));
        when(mapper.completeEvent(anyString(), anyString())).thenAnswer(call -> {
            events.get(call.getArgument(0)).setStatus("COMPLETED");
            return 1;
        });
        NormalizedPaymentEvent processing = new NormalizedPaymentEvent("processing_event", "ALIPAY", "provider_1",
                "group_1", "attempt_1", "PROCESSING", 100L, "CNY", Instant.parse("2026-11-29T02:00:00Z"), "TEST");
        NormalizedPaymentEvent success = event(100L);

        assertEquals("ACCEPTED", service.payment("processing_key_123456", processing).status());
        assertEquals("ACCEPTED", service.payment("success_key_12345678", success).status());
        assertEquals("ACCEPTED", service.payment("success_key_12345678", success).status());

        verify(settlementService, times(2)).apply(any(), any());
        assertEquals(2, events.size());
    }

    @Test
    void lateRefundUnknownEventAcknowledgesTheAlreadySuccessfulStoredRefund() throws Exception {
        NormalizedRefundEvent event = new NormalizedRefundEvent("refund_event", "123", "provider_refund",
                "UNKNOWN", 100L, "CNY", Instant.parse("2026-11-29T02:00:00Z"));
        CheckoutRefundIntent earlier = new CheckoutRefundIntent();
        earlier.setRefundId("123");
        earlier.setAmountFee(100L);
        earlier.setCurrency("CNY");
        earlier.setStatus("PROCESSING");
        CheckoutRefundIntent success = new CheckoutRefundIntent();
        success.setStatus("SUCCEEDED");
        when(mapper.getRefundById("123")).thenReturn(earlier, success);
        byte[] payload = new ObjectMapper().findAndRegisterModules().writeValueAsBytes(event);
        when(objectMapper.writeValueAsBytes(event)).thenReturn(payload);
        when(objectMapper.writeValueAsString(any())).thenReturn("ack");
        CheckoutPaymentEvent stored = new CheckoutPaymentEvent();
        stored.setEventId("refund_event");
        stored.setStatus("PROCESSING");
        stored.setRequestDigest(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload)));
        when(mapper.getEventById("refund_event")).thenReturn(stored);
        when(mapper.recordRefundEvent("123", "UNKNOWN", "provider_refund")).thenReturn(0);
        when(mapper.completeEvent("refund_event", "ack")).thenReturn(1);

        assertEquals("ACCEPTED", service.refund("refund_event_key_1234", event).status());
        verify(mapper).completeEvent("refund_event", "ack");
    }

    private NormalizedPaymentEvent event(long amount) {
        return new NormalizedPaymentEvent("event_1", "ALIPAY", "provider_1", "group_1", "attempt_1",
                "SUCCEEDED", amount, "CNY", Instant.parse("2026-11-29T02:00:00Z"), "TEST");
    }

    private CheckoutPaymentAttempt attempt() {
        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId("attempt_1"); attempt.setPaymentGroupId("group_1"); attempt.setChannel("ALIPAY");
        attempt.setMode("TEST"); attempt.setProviderTradeNo("provider_1"); attempt.setPayableFee(100L);
        return attempt;
    }

    private CheckoutPaymentEvent stored(NormalizedPaymentEvent payload, String status) throws Exception {
        CheckoutPaymentEvent event = new CheckoutPaymentEvent();
        event.setEventId(payload.eventId()); event.setEventType("PAYMENT"); event.setBusinessKey("ALIPAY:provider_1:" + payload.status());
        event.setOperationPath("/mall4cloud_payment/inside/events/payment"); event.setIdempotencyKey("idem_key_1234567890");
        byte[] payloadJson = new ObjectMapper().findAndRegisterModules().writeValueAsBytes(payload);
        event.setRequestDigest(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payloadJson)));
        event.setStatus(status);
        return event;
    }
}
