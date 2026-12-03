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
    private final GlobalTransactionStatusResolver globalTransactions=mock(GlobalTransactionStatusResolver.class);
    private final GlobalRefundCommitWitness commitWitness=mock(GlobalRefundCommitWitness.class);
    private final AftersaleRefundOutboxDispatcher dispatcher=new AftersaleRefundOutboxDispatcher(mapper,payment,globalTransactions,commitWitness);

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

    @Test void globallyPendingRefundIsReleasedOnlyAfterConfirmedCommit(){
        AftersaleRefundOutbox row=new AftersaleRefundOutbox();row.setAuthorizationId("auth-901");row.setBusinessKey("aftersale:901");row.setGlobalXid("xid-901");
        when(mapper.listGlobalPendingRefundOutbox(50)).thenReturn(List.of(row));
        when(globalTransactions.status("xid-901")).thenReturn("Committed");
        when(mapper.lockRefundOutbox(20)).thenReturn(List.of());

        dispatcher.dispatch();

        verify(mapper).activateGlobalRefundOutbox("auth-901","xid-901");
        verify(mapper,never()).cancelGlobalRefundOutbox(anyString(),anyString());
        verifyNoInteractions(payment);
    }

    @Test void globalRollbackCancelsGatedRefundAndUnknownStatusNeverDispatchesIt(){
        AftersaleRefundOutbox row=new AftersaleRefundOutbox();row.setAuthorizationId("auth-902");row.setBusinessKey("aftersale:902");row.setGlobalXid("xid-902");
        when(mapper.listGlobalPendingRefundOutbox(50)).thenReturn(List.of(row));
        when(globalTransactions.status("xid-902")).thenReturn("TimeoutRollbacked");
        when(mapper.lockRefundOutbox(20)).thenReturn(List.of());
        dispatcher.dispatch();
        verify(mapper).cancelGlobalRefundOutbox("auth-902","xid-902");
        verifyNoInteractions(payment);

        reset(mapper,payment,globalTransactions);
        row.setAuthorizationId("auth-903");row.setGlobalXid("xid-903");
        when(mapper.listGlobalPendingRefundOutbox(50)).thenReturn(List.of(row));
        when(globalTransactions.status("xid-903")).thenReturn("Committing");
        when(mapper.lockRefundOutbox(20)).thenReturn(List.of());
        dispatcher.dispatch();
        verify(mapper).deferGlobalRefundOutbox("auth-903","xid-903");
        verify(mapper,never()).activateGlobalRefundOutbox(anyString(),anyString());
        verify(mapper,never()).cancelGlobalRefundOutbox(anyString(),anyString());
        verifyNoInteractions(payment);
    }

    @Test void purgedTransactionRequiresTheDurableCommitWitnessBeforeDispatch(){
        AftersaleRefundOutbox row=globalPending();
        when(mapper.listGlobalPendingRefundOutbox(50)).thenReturn(List.of(row));
        when(globalTransactions.status(row.getGlobalXid())).thenReturn("Finished");
        when(commitWitness.committed(row)).thenReturn(true);
        when(mapper.lockRefundOutbox(20)).thenReturn(List.of(row));
        when(payment.createOrRecover(any())).thenReturn(ServerResponseEntity.success(refund("904")));

        dispatcher.dispatch();

        var calls=inOrder(commitWitness,mapper,payment);
        calls.verify(commitWitness).committed(row);
        calls.verify(mapper).activateGlobalRefundOutbox("auth-904","xid-904");
        calls.verify(mapper).lockRefundOutbox(20);
        calls.verify(payment).createOrRecover(new AftersaleRefundCreateDTO("aftersale:904","auth-904"));
        verify(mapper).updateRefundOutbox("auth-904","SENT",null);
    }

    @Test void purgedTransactionWithoutWitnessOrWithLockConflictStaysGated(){
        AftersaleRefundOutbox row=globalPending();
        when(mapper.listGlobalPendingRefundOutbox(50)).thenReturn(List.of(row));
        when(globalTransactions.status(row.getGlobalXid())).thenReturn("Finished");
        when(commitWitness.committed(row)).thenReturn(false)
                .thenThrow(new org.springframework.dao.CannotAcquireLockException("Global lock retained"));
        when(mapper.lockRefundOutbox(20)).thenReturn(List.of());

        dispatcher.dispatch(); dispatcher.dispatch();

        verify(mapper,times(2)).deferGlobalRefundOutbox("auth-904","xid-904");
        verify(mapper,never()).activateGlobalRefundOutbox(anyString(),anyString());
        verify(mapper,never()).cancelGlobalRefundOutbox(anyString(),anyString());
        verifyNoInteractions(payment);
    }

    @Test void unavailableCoordinatorNeverUsesTheFinishedWitness(){
        AftersaleRefundOutbox row=globalPending();
        when(mapper.listGlobalPendingRefundOutbox(50)).thenReturn(List.of(row));
        when(globalTransactions.status(row.getGlobalXid())).thenThrow(new IllegalStateException("TC unavailable"));
        when(mapper.lockRefundOutbox(20)).thenReturn(List.of());

        dispatcher.dispatch();

        verifyNoInteractions(commitWitness,payment);
        verify(mapper).deferGlobalRefundOutbox("auth-904","xid-904");
        verify(mapper,never()).activateGlobalRefundOutbox(anyString(),anyString());
    }

    private AftersaleRefundOutbox globalPending(){
        AftersaleRefundOutbox row=new AftersaleRefundOutbox();row.setAuthorizationId("auth-904");
        row.setBusinessKey("aftersale:904");row.setStatus("PENDING_GLOBAL");row.setGlobalXid("xid-904");return row;
    }

    private AftersaleRefundVO refund(String aftersaleId){
        return new AftersaleRefundVO("1001",aftersaleId,"500",1000L,"CNY","BALANCE","PROCESSING",
                0L,0L,List.of(),null,null,null,1L);
    }
}
