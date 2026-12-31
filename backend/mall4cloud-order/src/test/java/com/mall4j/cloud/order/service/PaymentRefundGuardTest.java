package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.feign.CheckoutPaymentFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PaymentRefundGuardTest {
    private final CheckoutPaymentFeignClient client=mock(CheckoutPaymentFeignClient.class);
    private final PaymentRefundGuard guard=new PaymentRefundGuard(client);
    @Test void onlyAuthoritativeTrueOrFalseIsReturned() {
        for(boolean value:new boolean[]{true,false}) {
            when(client.hasUnresolvedRefunds("group",7L)).thenReturn(ServerResponseEntity.success(value));
            assertEquals(value,guard.hasUnresolved("group",7L));
        }
    }
    @Test void missingFailureNullAndTransportResultsNeverEnableShipping() {
        when(client.hasUnresolvedRefunds("group",7L)).thenReturn(null);
        assertUnavailable();
        when(client.hasUnresolvedRefunds("group",7L)).thenReturn(ServerResponseEntity.showFailMsg("不可核验"));
        assertUnavailable();
        when(client.hasUnresolvedRefunds("group",7L)).thenReturn(ServerResponseEntity.success(null));
        assertUnavailable();
        when(client.hasUnresolvedRefunds("group",7L)).thenThrow(new IllegalStateException());
        assertUnavailable();
    }
    @Test void trustedInternalZeroSettlementDoesNotInventAPaymentAttempt() {
        var group=zero();
        assertFalse(guard.hasUnresolved(group,7L));
        group.setPaymentGroupId("exchange-"+"a".repeat(27));
        group.setSettlementAttemptId("zero"+PaidOrderCancellationService.hash(group.getPaymentGroupId()).substring(0,32));
        assertFalse(guard.hasUnresolved(group,7L));
        verifyNoInteractions(client);
    }
    @Test void zeroAmountAloneNeverBypassesOwnershipAndSettlementProof() {
        var group=zero();group.setUserId(8L);assertZeroUnavailable(group);
        group=zero();group.setStatus("OPEN");assertZeroUnavailable(group);
        group=zero();group.setSettlementAttemptId("zero-fake");assertZeroUnavailable(group);
        group=zero();group.setSettlementAttemptId(null);assertZeroUnavailable(group);
        group=zero();group.setSettlementAttemptId("cash-attempt");assertZeroUnavailable(group);
        group=zero();group.setSettlementAttemptId("zero"+"a".repeat(32));assertZeroUnavailable(group);
        verifyNoInteractions(client);
    }
    @Test void cashGroupsStillRequireThePaymentServicesAuthoritativeAnswer() {
        var group=zero();group.setPayableFee(1L);group.setPaymentGroupId("group");
        when(client.hasUnresolvedRefunds("group",7L)).thenReturn(ServerResponseEntity.success(true));
        assertTrue(guard.hasUnresolved(group,7L));
        when(client.hasUnresolvedRefunds("group",7L)).thenReturn(ServerResponseEntity.success(null));
        assertZeroUnavailable(group);
    }
    private CheckoutPaymentGroupVO zero() {
        var group=new CheckoutPaymentGroupVO();group.setPaymentGroupId("12345678-1234-1234-1234-123456789abc");group.setUserId(7L);
        group.setStatus("PAID");group.setPayableFee(0L);group.setSettlementAttemptId("zero"+group.getPaymentGroupId().replace("-",""));return group;
    }
    private void assertZeroUnavailable(CheckoutPaymentGroupVO group) {
        assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,()->guard.hasUnresolved(group,7L)).getCode());
    }
    private void assertUnavailable() { assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,()->guard.hasUnresolved("group",7L)).getCode()); }
}
