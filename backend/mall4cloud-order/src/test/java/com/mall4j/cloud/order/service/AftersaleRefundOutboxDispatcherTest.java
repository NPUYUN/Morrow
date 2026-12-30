package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.dto.AftersaleRefundCreateDTO;
import com.mall4j.cloud.api.order.feign.AftersaleRefundFeignClient;
import com.mall4j.cloud.api.order.vo.AftersaleRefundVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.model.AftersaleEntity;
import com.mall4j.cloud.order.model.AftersaleRefundAuthorization;
import com.mall4j.cloud.order.model.AftersaleRefundOutbox;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AftersaleRefundOutboxDispatcherTest {
    final AftersaleMapper mapper=mock(AftersaleMapper.class);
    final AftersaleRefundFeignClient payment=mock(AftersaleRefundFeignClient.class);
    final MerchantAftersaleService aftersales=mock(MerchantAftersaleService.class);
    final GlobalTransactionStatusResolver global=mock(GlobalTransactionStatusResolver.class);
    final GlobalRefundCommitWitness witness=mock(GlobalRefundCommitWitness.class);
    final AftersaleRefundOutboxWorker worker=new AftersaleRefundOutboxWorker(mapper,payment,aftersales);
    final AftersaleRefundOutboxDispatcher dispatcher=new AftersaleRefundOutboxDispatcher(mapper,global,witness,worker);

    private AftersaleRefundOutbox setup(long amount) {
        var row=new AftersaleRefundOutbox();row.setOutboxId(1L);row.setAttemptCount(0);row.setStatus("PENDING");
        row.setAuthorizationId("auth-900");row.setBusinessKey("aftersale:900");
        var auth=new AftersaleRefundAuthorization();auth.setAuthorizationId("auth-900");auth.setBusinessKey("aftersale:900");
        auth.setAftersaleId(900L);auth.setOrderId(500L);auth.setUserId(7L);auth.setShopId(200L);
        auth.setAmountFee(amount);auth.setRefundGoodsFee(amount);auth.setRefundFreightFee(0L);auth.setCurrency("CNY");
        var after=new AftersaleEntity();after.setAftersaleId(900L);after.setOrderId(500L);after.setUserId(7L);after.setShopId(200L);
        after.setRefundAuthorizationId("auth-900");after.setRefundGoodsFee(amount);after.setRefundFreightFee(0L);after.setStatus("REFUNDING");
        when(mapper.getRefundAuthorization("aftersale:900","auth-900")).thenReturn(auth);
        when(mapper.getMerchant(900L,200L)).thenReturn(after);
        return row;
    }

    @Test void claimAndFinishUseTheSameLeaseAndOriginalPaymentIntent() {
        var row=setup(1000);
        when(mapper.lockRefundOutbox(1)).thenReturn(List.of(row));
        when(mapper.claimRefundOutbox(row)).thenReturn(1);
        when(mapper.finishRefundClaim(row,"SENT",null)).thenReturn(1);
        when(payment.createOrRecover(any())).thenReturn(ServerResponseEntity.success(refund("900",1000L)));
        var claim=worker.claimOne();assertEquals(1,claim.getAttemptCount());
        var id=worker.dispatchClaim(claim);assertEquals("1001",id);
        assertTrue(worker.finishClaim(claim,true));worker.publishReference(claim,id);
        verify(payment).createOrRecover(new AftersaleRefundCreateDTO("aftersale:900","auth-900"));
        verify(aftersales).recordRefundReference("aftersale:900","auth-900","1001");
        verify(mapper,never()).updateRefundOutbox(anyString(),anyString(),any());
    }

    @Test void mismatchedAuthorizationNeverCallsPaymentOrZeroSettlement() {
        var row=setup(0);row.setAuthorizationId("other");
        var wrong=mapper.getRefundAuthorization("aftersale:900","auth-900");
        when(mapper.getRefundAuthorization("aftersale:900","other")).thenReturn(wrong);
        assertThrows(IllegalStateException.class,()->worker.dispatchClaim(row));
        verifyNoInteractions(payment,aftersales);
    }

    @Test void wrongRefundAmountOrAftersaleCannotPublishReference() {
        var row=setup(1000);
        when(payment.createOrRecover(any())).thenReturn(ServerResponseEntity.success(refund("901",999L)));
        assertThrows(IllegalStateException.class,()->worker.dispatchClaim(row));
        verifyNoInteractions(aftersales);
    }

    @Test void mismatchedAmountsAndForeignAfterSaleNeverDispatch() {
        var row=setup(1000);
        var auth=mapper.getRefundAuthorization("aftersale:900","auth-900");
        auth.setAmountFee(999L);
        assertThrows(IllegalStateException.class,()->worker.dispatchClaim(row));
        auth.setAmountFee(1000L);
        var after=mapper.getMerchant(900L,200L);after.setOrderId(501L);
        assertThrows(IllegalStateException.class,()->worker.dispatchClaim(row));
        verifyNoInteractions(payment,aftersales);
    }

    @Test void zeroCashUsesOnlyTheValidatedInternalSettlement() {
        var row=setup(0);assertNull(worker.dispatchClaim(row));
        verify(aftersales).settleZeroRefund("aftersale:900","auth-900");verifyNoInteractions(payment);
    }

    @Test void globalUnknownNeverMutatesTheAtRowAndCursorAdvances() {
        var row=globalPending(1,"auth-1","xid-1");
        var next=globalPending(2,"auth-2","xid-2");
        when(mapper.maxGlobalPendingRefundOutboxId()).thenReturn(2L);
        when(mapper.listGlobalPendingRefundOutbox(50,0,2)).thenReturn(List.of(row,next));
        when(global.status("xid-1")).thenReturn("Committing");
        when(global.status("xid-2")).thenThrow(new IllegalStateException("TC unavailable"));
        dispatcher.resolveGlobalPending();
        verify(mapper,never()).activateGlobalRefundOutbox(anyString(),anyString());
        verify(mapper,never()).cancelGlobalRefundOutbox(anyString(),anyString());
        verifyNoInteractions(payment,witness);
        verify(mapper).listGlobalPendingRefundOutbox(50,0,2);
    }

    @Test void onlyConfirmedGlobalOutcomesChangeTheRow() {
        var a=globalPending(1,"auth-1","xid-1");var b=globalPending(2,"auth-2","xid-2");
        var c=globalPending(3,"auth-3","xid-3");var d=globalPending(4,"auth-4","xid-4");
        when(mapper.maxGlobalPendingRefundOutboxId()).thenReturn(4L);
        when(mapper.listGlobalPendingRefundOutbox(50,0,4)).thenReturn(List.of(a,b,c,d));
        when(global.status("xid-1")).thenReturn("Committed");when(global.status("xid-2")).thenReturn("Finished");
        when(global.status("xid-3")).thenReturn("TimeoutRollbacked");when(global.status("xid-4")).thenReturn("Finished");
        when(witness.committed(b)).thenReturn(true);when(witness.committed(d)).thenReturn(false);
        dispatcher.resolveGlobalPending();
        verify(mapper).activateGlobalRefundOutbox("auth-1","xid-1");
        verify(mapper).activateGlobalRefundOutbox("auth-2","xid-2");
        verify(mapper).cancelGlobalRefundOutbox("auth-3","xid-3");
        verify(mapper,never()).activateGlobalRefundOutbox("auth-4","xid-4");
    }

    @Test void fixedUpperBoundRevisitsOldRowsDespiteContinuousArrivals() {
        for(int initialSize:new int[]{2,50,51,100}) {
            var m=mock(AftersaleMapper.class);var tc=mock(GlobalTransactionStatusResolver.class);
            var d=new AftersaleRefundOutboxDispatcher(m,tc,witness,worker);
            var rows=new java.util.ArrayList<AftersaleRefundOutbox>();
            for(int i=1;i<=initialSize;i++) rows.add(globalPending(i,"auth-"+i,"xid-"+i));
            when(m.maxGlobalPendingRefundOutboxId()).thenAnswer(call->(long)rows.size());
            when(m.listGlobalPendingRefundOutbox(eq(50),anyLong(),anyLong())).thenAnswer(call->{
                long after=call.getArgument(1),upper=call.getArgument(2);
                var page=rows.stream().filter(r->r.getOutboxId()>after&&r.getOutboxId()<=upper).limit(50).toList();
                int next=rows.size()+1;rows.add(globalPending(next,"auth-"+next,"xid-"+next));
                return page;
            });
            when(tc.status(anyString())).thenReturn("Committing");
            when(tc.status("xid-1")).thenReturn("Committing","Committed");
            try {
                int pages=(initialSize+49)/50;
                for(int i=0;i<pages+1;i++) d.resolveGlobalPending();
                verify(m).activateGlobalRefundOutbox("auth-1","xid-1");
                verify(tc,times(2)).status("xid-1");
            } finally { d.stop(); }
        }
    }

    private AftersaleRefundOutbox globalPending(long id,String auth,String xid) {
        var row=new AftersaleRefundOutbox();row.setOutboxId(id);row.setAuthorizationId(auth);
        row.setBusinessKey("aftersale:"+id);row.setStatus("PENDING_GLOBAL");row.setGlobalXid(xid);return row;
    }
    private AftersaleRefundVO refund(String after,long amount) {
        return new AftersaleRefundVO("1001",after,"500",amount,"CNY","BALANCE","PROCESSING",0L,0L,List.of(),null,null,null,1L);
    }
}
