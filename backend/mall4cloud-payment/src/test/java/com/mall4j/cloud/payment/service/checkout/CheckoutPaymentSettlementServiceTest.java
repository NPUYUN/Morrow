package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.api.order.dto.CheckoutPaymentGroupStateDTO;
import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.bo.PayInfoResultBO;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.service.PayInfoService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutPaymentSettlementServiceTest {
    @Mock private CheckoutPaymentAttemptMapper attemptMapper;
    @Mock private OrderFeignClient orderFeignClient;
    @Mock private PayInfoService payInfoService;
    @Mock private CheckoutExceptionalRefundService exceptionalRefundService;
    @InjectMocks private CheckoutPaymentSettlementService service;

    @Test
    void verifiedPaymentAdvancesOnlyTheOrderIdsReturnedByItsCurrentPaymentGroup() {
        CheckoutPaymentAttempt attempt = attempt("attempt-current", "group-current", "PENDING", List.of(101L, 202L));
        CheckoutPaymentGroupVO open = group("group-current", 7L, "OPEN", List.of(101L, 202L));
        CheckoutPaymentGroupVO paid = group("group-current", 7L, "PAID", List.of(101L, 202L));
        paid.setSettlementAttemptId("attempt-current");
        when(orderFeignClient.getCheckoutPaymentGroup("group-current")).thenReturn(ServerResponseEntity.success(open));
        when(orderFeignClient.transitionCheckoutPaymentGroup(any(CheckoutPaymentGroupStateDTO.class)))
                .thenReturn(ServerResponseEntity.success(paid));
        when(attemptMapper.updateStatus("attempt-current", "PENDING", "SUCCEEDED", "provider-tx-1",
                900L, 1_795_000_000_000L, null)).thenReturn(1);

        service.apply(attempt, new PaymentProviderResult("SUCCEEDED", "CNY", 900L,
                "provider-tx-1", new Date(1_795_000_000_000L), null));

        ArgumentCaptor<CheckoutPaymentGroupStateDTO> transition = ArgumentCaptor.forClass(CheckoutPaymentGroupStateDTO.class);
        verify(orderFeignClient).transitionCheckoutPaymentGroup(transition.capture());
        assertEquals("group-current", transition.getValue().getPaymentGroupId());
        assertEquals("attempt-current", transition.getValue().getPaymentAttemptId());
        verify(payInfoService).paySuccess(any(PayInfoResultBO.class), eq(List.of(101L, 202L)));
        verifyNoMoreInteractions(payInfoService);
    }

    @Test
    void lateSuccessForReplacedGroupDoesNotAdvanceItsOldOrders() {
        CheckoutPaymentAttempt attempt = attempt("attempt-old", "group-old", "PENDING", List.of(101L));
        CheckoutPaymentGroupVO replaced = group("group-old", 7L, "REPLACED", List.of());
        when(orderFeignClient.getCheckoutPaymentGroup("group-old")).thenReturn(ServerResponseEntity.success(replaced));
        when(attemptMapper.updateStatus("attempt-old", "PENDING", "SUCCEEDED", "late-provider-tx",
                500L, 1_795_000_000_000L, null)).thenReturn(1);

        service.apply(attempt, new PaymentProviderResult("SUCCEEDED", "CNY", 500L,
                "late-provider-tx", new Date(1_795_000_000_000L), null));

        verify(exceptionalRefundService).refundLatePayment(attempt);
        verify(orderFeignClient, never()).transitionCheckoutPaymentGroup(any());
        verifyNoInteractions(payInfoService);
    }

    private CheckoutPaymentAttempt attempt(String attemptId, String groupId, String status, List<Long> orderIds) {
        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId(attemptId);
        attempt.setPaymentGroupId(groupId);
        attempt.setUserId(7L);
        attempt.setPayId(8001L);
        attempt.setPayableFee(orderIds.size() == 2 ? 900L : 500L);
        attempt.setStatus(status);
        return attempt;
    }

    private CheckoutPaymentGroupVO group(String groupId, long userId, String status, List<Long> orderIds) {
        CheckoutPaymentGroupVO group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId(groupId);
        group.setUserId(userId);
        group.setStatus(status);
        group.setOrderIds(orderIds);
        return group;
    }
}
