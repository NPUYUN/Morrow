package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.model.CheckoutPaymentFence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutPaymentIntentServiceTest {
    @Mock private CheckoutPaymentAttemptMapper mapper;
    @Mock private OrderFeignClient orderFeignClient;
    @Mock private PaymentAdapter paymentAdapter;
    @Mock private CheckoutPaymentSettlementService settlementService;
    @InjectMocks private CheckoutPaymentIntentService service;

    @Test
    void aFrozenFenceRejectsACommittedButNotYetDispatchedIntent() {
        CheckoutPaymentGroupVO group = group("OPEN");
        CheckoutPaymentAttempt attempt = attempt("CREATING");
        when(mapper.getByKey(7L, "/mall4cloud_payment/a/payment/groups/group/attempts", "same-key-1234567890")).thenReturn(null);
        when(mapper.lockFence("group")).thenReturn(fence("FROZEN"));

        CheckoutPaymentException error = assertThrows(CheckoutPaymentException.class, () -> service.reserve(attempt, group));

        assertEquals("PAYMENT_GROUP_CLOSED", error.getReason());
        verify(mapper, never()).insertIgnore(any());
    }

    @Test
    void closeWinsTheFenceAndAStaleDispatcherCannotCallTheProvider() {
        CheckoutPaymentAttempt attempt = attempt("CREATING");
        when(mapper.getById("attempt", 7L)).thenReturn(attempt);
        when(mapper.lockFence("group")).thenReturn(fence("FROZEN"));
        when(mapper.updateStatus("attempt", "CREATING", "CLOSED", null, null, null,
                "支付组已冻结，未向渠道发出支付请求")).thenAnswer(invocation -> {
            attempt.setStatus("CLOSED");
            return 1;
        });

        CheckoutPaymentAttempt result = service.dispatch("attempt", 7L);

        assertEquals("CLOSED", result.getStatus());
        verify(paymentAdapter, never()).create(any());
    }

    @Test
    void aPersistedIntentWithAnOrderSideCloseIsNotDispatched() {
        CheckoutPaymentAttempt attempt = attempt("CREATING");
        when(mapper.getById("attempt", 7L)).thenReturn(attempt);
        when(mapper.lockFence("group")).thenReturn(fence("OPEN"));
        when(orderFeignClient.getCheckoutPaymentGroup("group")).thenReturn(ServerResponseEntity.success(group("FROZEN")));
        when(mapper.transitionFence("group", 7L, "OPEN", "FROZEN")).thenReturn(1);
        when(mapper.updateStatus("attempt", "CREATING", "CLOSED", null, null, null,
                "支付组已冻结、关闭或超过截止，未向渠道发出支付请求")).thenAnswer(invocation -> {
            attempt.setStatus("CLOSED");
            return 1;
        });

        CheckoutPaymentAttempt result = service.dispatch("attempt", 7L);

        assertEquals("CLOSED", result.getStatus());
        verify(paymentAdapter, never()).create(any());
    }

    private CheckoutPaymentGroupVO group(String status) {
        CheckoutPaymentGroupVO group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId("group");
        group.setUserId(7L);
        group.setStatus(status);
        group.setExpiresAtEpochMs(Instant.now().plusSeconds(300).toEpochMilli());
        return group;
    }

    private CheckoutPaymentAttempt attempt(String status) {
        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId("attempt");
        attempt.setPaymentGroupId("group");
        attempt.setUserId(7L);
        attempt.setOperationPath("/mall4cloud_payment/a/payment/groups/group/attempts");
        attempt.setIdempotencyKey("same-key-1234567890");
        attempt.setStatus(status);
        return attempt;
    }

    private CheckoutPaymentFence fence(String state) {
        CheckoutPaymentFence fence = new CheckoutPaymentFence();
        fence.setPaymentGroupId("group");
        fence.setUserId(7L);
        fence.setFenceState(state);
        return fence;
    }
}
