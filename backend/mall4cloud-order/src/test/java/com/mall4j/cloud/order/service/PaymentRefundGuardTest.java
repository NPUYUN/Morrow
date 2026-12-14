package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.feign.CheckoutPaymentFeignClient;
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
    private void assertUnavailable() { assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,()->guard.hasUnresolved("group",7L)).getCode()); }
}
