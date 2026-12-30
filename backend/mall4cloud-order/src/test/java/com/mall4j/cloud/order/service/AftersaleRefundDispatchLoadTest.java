package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.model.AftersaleRefundOutbox;
import org.junit.jupiter.api.Test;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AftersaleRefundDispatchLoadTest {
    @Test void wakeWhileAllWorkersObserveEmptyIsRecheckedWithoutAnotherTick() throws Exception {
        var worker=mock(AftersaleRefundOutboxWorker.class);
        var entered=new CountDownLatch(4);var release=new CountDownLatch(1);var finished=new CountDownLatch(1);
        var calls=new AtomicInteger();var available=new java.util.concurrent.atomic.AtomicBoolean();
        when(worker.claimOne()).thenAnswer(call->{
            if(calls.incrementAndGet()<=4) {
                entered.countDown();assertTrue(release.await(5,TimeUnit.SECONDS));return null;
            }
            return available.compareAndSet(true,false)?new AftersaleRefundOutbox():null;
        });
        when(worker.finishClaim(any(),eq(true))).thenAnswer(call->{finished.countDown();return true;});
        var dispatcher=new AftersaleRefundOutboxDispatcher(mock(AftersaleMapper.class),
                mock(GlobalTransactionStatusResolver.class),mock(GlobalRefundCommitWitness.class),worker);
        try {
            dispatcher.ready(new RefundOutboxReady());
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            available.set(true);
            dispatcher.ready(new RefundOutboxReady());
            release.countDown();
            assertTrue(finished.await(5,TimeUnit.SECONDS),"coalesced wake must trigger a fresh claim");
            assertFalse(available.get());
        } finally {release.countDown();dispatcher.stop();}
    }

    @Test void twoDispatchersCanWakeTogetherWithoutRepeatingClaimedWork() throws Exception {
        // The queue models SKIP LOCKED claims. Database locking itself needs MySQL integration.
        var claims=new java.util.concurrent.ConcurrentLinkedQueue<Integer>();
        for(int i=0;i<120;i++)claims.add(i);
        var seen=java.util.concurrent.ConcurrentHashMap.<Integer>newKeySet();
        var duplicate=new AtomicInteger();
        var done=new CountDownLatch(120);
        var worker=mock(AftersaleRefundOutboxWorker.class);
        when(worker.claimOne()).thenAnswer(call->{
            Integer id=claims.poll();
            if(id==null)return null;
            if(!seen.add(id))duplicate.incrementAndGet();
            done.countDown();
            return new AftersaleRefundOutbox();
        });
        var first=new AftersaleRefundOutboxDispatcher(mock(AftersaleMapper.class),
                mock(GlobalTransactionStatusResolver.class),mock(GlobalRefundCommitWitness.class),worker);
        var second=new AftersaleRefundOutboxDispatcher(mock(AftersaleMapper.class),
                mock(GlobalTransactionStatusResolver.class),mock(GlobalRefundCommitWitness.class),worker);
        try {
            first.ready(new RefundOutboxReady());
            second.ready(new RefundOutboxReady());
            assertTrue(done.await(10,TimeUnit.SECONDS));
            assertEquals(120,seen.size());
            assertEquals(0,duplicate.get());
        } finally {first.stop();second.stop();}
    }

    @Test void committedWakeupDrainsMoreThanOldBatchWithBoundedWorkers() throws Exception {
        for(int count:new int[]{50,120}) {
            var worker=mock(AftersaleRefundOutboxWorker.class);
            var remaining=new AtomicInteger(count);
            var active=new AtomicInteger();
            var peak=new AtomicInteger();
            var done=new CountDownLatch(count);
            when(worker.claimOne()).thenAnswer(call->{
                int number=remaining.getAndDecrement();
                if(number<=0)return null;
                return new AftersaleRefundOutbox();
            });
            when(worker.dispatchClaim(any())).thenAnswer(call->{
                int concurrent=active.incrementAndGet();
                peak.accumulateAndGet(concurrent,Math::max);
                try { Thread.sleep(15); } finally { active.decrementAndGet();done.countDown(); }
                return null;
            });
            when(worker.finishClaim(any(),eq(true))).thenReturn(true);
            var dispatcher=new AftersaleRefundOutboxDispatcher(mock(AftersaleMapper.class),
                    mock(GlobalTransactionStatusResolver.class),mock(GlobalRefundCommitWitness.class),worker);
            long start=System.nanoTime();
            try {
                dispatcher.ready(new RefundOutboxReady());
                assertTrue(done.await(10,TimeUnit.SECONDS));
                assertTrue(peak.get()>1 && peak.get()<=8);
                System.out.printf("synthetic dispatch count=%d peak=%d elapsedMs=%d%n",count,peak.get(),
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start));
            } finally { dispatcher.stop(); }
        }
    }
}
