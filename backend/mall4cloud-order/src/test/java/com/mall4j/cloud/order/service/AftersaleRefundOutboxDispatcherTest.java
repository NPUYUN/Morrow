package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.dto.AftersaleRefundCreateDTO;
import com.mall4j.cloud.api.order.feign.AftersaleRefundFeignClient;
import com.mall4j.cloud.api.order.vo.AftersaleRefundVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.model.AftersaleRefundOutbox;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AftersaleRefundOutboxDispatcherTest {
    private final AftersaleMapper mapper=mock(AftersaleMapper.class);
    private final AftersaleRefundFeignClient payment=mock(AftersaleRefundFeignClient.class);
    private final AftersaleRefundOutboxDispatcher dispatcher=new AftersaleRefundOutboxDispatcher(mapper,payment);

    @Test void lostResponseRetriesTheSameIntentAndAcceptsOnlyItsRefundProjection(){
        AftersaleRefundOutbox row=new AftersaleRefundOutbox();row.setAuthorizationId("auth-900");row.setBusinessKey("aftersale:900");
        when(mapper.lockRefundOutbox(20)).thenReturn(List.of(row));
        when(payment.createOrRecover(any())).thenThrow(new IllegalStateException("lost response"))
                .thenReturn(ServerResponseEntity.success(refund("900")));

        dispatcher.dispatch();dispatcher.dispatch();

        verify(payment,times(2)).createOrRecover(new AftersaleRefundCreateDTO("aftersale:900","auth-900"));
        verify(mapper).updateRefundOutbox("auth-900","UNKNOWN","SERVICE_UNAVAILABLE");
        verify(mapper).updateRefundOutbox("auth-900","SENT",null);
    }

    @Test void responseForAnotherAftersaleCannotMarkIntentSent(){
        AftersaleRefundOutbox row=new AftersaleRefundOutbox();row.setAuthorizationId("auth-900");row.setBusinessKey("aftersale:900");
        when(mapper.lockRefundOutbox(20)).thenReturn(List.of(row));
        when(payment.createOrRecover(any())).thenReturn(ServerResponseEntity.success(refund("901")));

        dispatcher.dispatch();

        verify(mapper).updateRefundOutbox("auth-900","UNKNOWN","SERVICE_UNAVAILABLE");
        verify(mapper,never()).updateRefundOutbox("auth-900","SENT",null);
    }

    private AftersaleRefundVO refund(String aftersaleId){
        return new AftersaleRefundVO("1001",aftersaleId,"500",1000L,"CNY","BALANCE","PROCESSING",
                0L,0L,List.of(),null,null,null,1L);
    }
}
