package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.model.AftersaleRefundOutbox;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.*;

/** Wake on confirmed activation; the schedule also recovers lost wake-ups and gated rows. */
@Component
public class AftersaleRefundOutboxDispatcher {
    private static final Logger log=LoggerFactory.getLogger(AftersaleRefundOutboxDispatcher.class);
    private static final int WORKERS=4, CLAIMS_PER_WORKER=40;
    private final AftersaleMapper mapper;
    private final GlobalTransactionStatusResolver globalTransactions;
    private final GlobalRefundCommitWitness commitWitness;
    private final AftersaleRefundOutboxWorker worker;
    private int running;
    private long wakeGeneration;
    private long globalCursor,globalUpperBound;
    private final Object globalScanLock=new Object();
    private final ExecutorService executor=Executors.newFixedThreadPool(WORKERS, r -> {
        Thread t=new Thread(r,"aftersale-refund-dispatch");
        t.setDaemon(true);
        return t;
    });

    public AftersaleRefundOutboxDispatcher(AftersaleMapper mapper,GlobalTransactionStatusResolver globalTransactions,
                                            GlobalRefundCommitWitness commitWitness,AftersaleRefundOutboxWorker worker) {
        this.mapper=mapper;
        this.globalTransactions=globalTransactions;
        this.commitWitness=commitWitness;
        this.worker=worker;
    }

    @EventListener
    public void ready(RefundOutboxReady event) { kick(); }

    @Scheduled(fixedDelay=5000)
    public void dispatch() {
        kick(); // A slow TC lookup must not hold up already committed refund work.
        try { resolveGlobalPending(); }
        finally { kick(); }
    }

    // At most WORKERS tasks may be submitted, including queued tasks. A failed worker leaves
    // its row durable for the next scheduled pass. Each claim has its own transaction.
    private synchronized void kick() {
        if(executor.isShutdown()) return;
        wakeGeneration++;
        while(running<WORKERS) {
            running++;
            try {
                executor.execute(this::runWorker);
            } catch(RejectedExecutionException stopped) {
                running--;
                return;
            }
        }
    }

    private void runWorker() {
        boolean released=false;
        try {
            int claims=0;
            while(claims<CLAIMS_PER_WORKER) {
                long observed;
                synchronized(this) { observed=wakeGeneration; }
                var item=worker.claimOne();
                if(item==null) {
                    synchronized(this) {
                        if(observed!=wakeGeneration) continue;
                        // Check and release atomically with kick, so a concurrent wake cannot be lost.
                        running--;released=true;return;
                    }
                }
                claims++;
                String refundId;
                try { refundId=worker.dispatchClaim(item); }
                catch(RuntimeException failed) {
                    worker.finishClaim(item,false);
                    continue;
                }
                if(worker.finishClaim(item,true)) {
                    try { worker.publishReference(item,refundId); }
                    catch(RuntimeException failed) { log.warn("Refund reference awaits durable result event"); }
                }
            }
            synchronized(this) { running--;released=true;kick(); }
        } catch(RuntimeException ex) {
            log.warn("Aftersale refund dispatch remains pending");
        } finally {
            if(!released) synchronized(this) { running--; }
        }
    }

    void resolveGlobalPending() {
        // TC calls may be slow; keep them off the worker wake-up monitor.
        synchronized(globalScanLock) { scanGlobalPending(); }
    }

    private void scanGlobalPending() {
        if(globalUpperBound==0) {
            Long max=mapper.maxGlobalPendingRefundOutboxId();
            if(max==null||max<=0) return;
            globalUpperBound=max;
        }
        List<AftersaleRefundOutbox> pending=mapper.listGlobalPendingRefundOutbox(50,globalCursor,globalUpperBound);
        if(pending==null||pending.isEmpty()) { globalCursor=0;globalUpperBound=0;return; }
        for(AftersaleRefundOutbox item:pending) {
            if(item.getOutboxId()!=null) globalCursor=item.getOutboxId();
            try {
                String status=globalTransactions.status(item.getGlobalXid());
                if("Committed".equals(status)) {
                    mapper.activateGlobalRefundOutbox(item.getAuthorizationId(),item.getGlobalXid());
                    continue;
                }
                if("Finished".equals(status)&&commitWitness.committed(item))
                    mapper.activateGlobalRefundOutbox(item.getAuthorizationId(),item.getGlobalXid());
                else if("Rollbacked".equals(status)||"TimeoutRollbacked".equals(status))
                    mapper.cancelGlobalRefundOutbox(item.getAuthorizationId(),item.getGlobalXid());
                // An unresolved AT row must remain unchanged for rollback image validation.
            } catch(RuntimeException unknown) {
                log.warn("Global refund commit remains unverified");
            }
        }
        if(pending.size()<50||globalCursor>=globalUpperBound) { globalCursor=0;globalUpperBound=0; }
    }

    @PreDestroy
    public void stop() { executor.shutdown(); }
}
