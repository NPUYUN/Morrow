package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.bo.PayInfoBO;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.dto.PayInfoDTO;
import com.mall4j.cloud.payment.service.PayInfoService;
import com.mall4j.cloud.payment.vo.CheckoutPaymentAttemptVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutPaymentAttemptServiceTest {
    @Mock private CheckoutPaymentAttemptMapper attemptMapper;
    @Mock private OrderFeignClient orderFeignClient;
    @Mock private PayInfoService payInfoService;
    @Mock private PaymentAdapter paymentAdapter;
    @Mock private CheckoutPaymentSettlementService settlementService;
    @InjectMocks private CheckoutPaymentAttemptService service;

    @Test
    void failedAttemptCanBeRetriedWithANewIdempotencyKey() {
        when(orderFeignClient.getCheckoutPaymentGroup("group")).thenReturn(ServerResponseEntity.success(group()));
        when(paymentAdapter.enabled()).thenReturn(true);
        when(paymentAdapter.create(any())).thenReturn(
                new PaymentProviderResult("FAILED", "CNY", null, "declined-1", null, "declined"),
                new PaymentProviderResult("PENDING", "CNY", null, "pending-2", null, null));
        when(attemptMapper.getById(anyString(), eq(7L))).thenReturn(null);
        when(attemptMapper.insertIgnore(any())).thenReturn(1);
        doAnswer(invocation -> {
            CheckoutPaymentAttempt attempt = invocation.getArgument(0);
            attempt.setStatus("FAILED");
            attempt.setFailureReason("declined");
            return null;
        }).when(settlementService).apply(any(), argThat(result -> "FAILED".equals(result.status())));
        when(payInfoService.pay(eq(7L), any())).thenReturn(payInfo(400L), payInfo(401L));
        when(attemptMapper.countOpenByGroup("group")).thenReturn(0);

        CheckoutPaymentAttemptVO failed = service.create(7L, "group", "failed-key-12345678", "TEST");
        CheckoutPaymentAttemptVO retry = service.create(7L, "group", "retry-key-123456789", "TEST");

        assertEquals("FAILED", failed.status());
        assertEquals("PENDING", retry.status());
        verify(attemptMapper, times(2)).countOpenByGroup("group");
        verify(paymentAdapter, times(2)).create(any());
        verify(payInfoService, times(2)).pay(eq(7L), argThat((PayInfoDTO dto) -> dto.getOrderIds().equals(List.of(101L, 202L))));
    }

    @Test
    void unknownAttemptIsQueriedAgainAndRemainsUnknownUntilProviderResolvesIt() {
        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId("attempt-unknown");
        attempt.setPaymentGroupId("group");
        attempt.setUserId(7L);
        attempt.setPayableFee(900L);
        attempt.setStatus("UNKNOWN");
        attempt.setExpiresAtEpochMs(Instant.now().plusSeconds(100).toEpochMilli());
        when(attemptMapper.getById("attempt-unknown", 7L)).thenReturn(attempt);
        when(paymentAdapter.query(attempt)).thenReturn(new PaymentProviderResult("UNKNOWN", null, null, null, null, "unresolved"));

        CheckoutPaymentAttemptVO result = service.getAttempt(7L, "attempt-unknown");

        assertEquals("UNKNOWN", result.status());
        verify(paymentAdapter).query(attempt);
        verify(settlementService).apply(attempt, new PaymentProviderResult("UNKNOWN", null, null, null, null, "unresolved"));
    }

    private CheckoutPaymentGroupVO group() {
        CheckoutPaymentGroupVO group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId("group");
        group.setUserId(7L);
        group.setStatus("OPEN");
        group.setPayableFee(900L);
        group.setExpiresAtEpochMs(Instant.now().plusSeconds(1200).toEpochMilli());
        group.setOrderIds(List.of(101L, 202L));
        return group;
    }

    private PayInfoBO payInfo(long payId) {
        PayInfoBO info = new PayInfoBO();
        info.setPayId(payId);
        info.setPayAmount(900L);
        return info;
    }

}
