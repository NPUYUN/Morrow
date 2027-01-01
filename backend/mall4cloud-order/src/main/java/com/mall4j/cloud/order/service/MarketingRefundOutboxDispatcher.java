package com.mall4j.cloud.order.service;

import com.mall4j.cloud.common.database.util.OutboxWakeup;
import jakarta.annotation.PreDestroy;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
public class MarketingRefundOutboxDispatcher {
    private static final Logger log=LoggerFactory.getLogger(MarketingRefundOutboxDispatcher.class);
    private final MarketingRefundOutboxService service;
    private final OutboxWakeup wakeup = new OutboxWakeup("refund-rights-delivery", this::deliverDue);
    public MarketingRefundOutboxDispatcher(MarketingRefundOutboxService service){this.service=service;}

    @TransactionalEventListener
    public void ready(MarketingRefundOutboxService.CompensationReady event) {
        wakeup.signal();
    }

    @PreDestroy
    public void stop() {
        wakeup.close();
    }

    @Scheduled(fixedDelayString="${morrow.marketing.refund-recovery-poll-ms:5000}")
    public void dispatch(){
        // Recover confirmed refund rights that raced ahead of the paid-settlement marker. Each
        // iteration is independently idempotent and never calls the payment refund API.
        for(int recovered=0;recovered<20;recovered++) {
            try{if(service.recoverOneMissingCompletedRefund()==0)break;}
            catch(RuntimeException e){log.warn("Confirmed marketing refund recovery remains pending");break;}
        }
        wakeup.signal();
    }

    private boolean deliverDue() {
        boolean advanced = false;
        for(Long id:service.dueIds()) {
            try{if (service.dispatchOne(id)) advanced = true;}
            catch(RuntimeException e){log.warn("Marketing refund remains pending; outboxId={}",id);}
        }
        return advanced;
    }
}
