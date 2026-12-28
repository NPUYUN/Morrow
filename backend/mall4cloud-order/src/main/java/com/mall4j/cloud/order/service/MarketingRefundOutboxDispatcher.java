package com.mall4j.cloud.order.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
public class MarketingRefundOutboxDispatcher {
    private static final Logger log=LoggerFactory.getLogger(MarketingRefundOutboxDispatcher.class);
    private final MarketingRefundOutboxService service;
    public MarketingRefundOutboxDispatcher(MarketingRefundOutboxService service){this.service=service;}
    @Scheduled(fixedDelayString="${morrow.marketing.refund-recovery-poll-ms:5000}")
    public void dispatch(){
        // Recover confirmed refund rights that raced ahead of the paid-settlement marker. Each
        // iteration is independently idempotent and never calls the payment refund API.
        for(int recovered=0;recovered<20;recovered++) {
            try{if(service.recoverOneMissingCompletedRefund()==0)break;}
            catch(RuntimeException e){log.warn("Confirmed marketing refund recovery remains pending");break;}
        }
        for(Long id:service.dueIds()) {
            try{service.dispatchOne(id);}
            catch(RuntimeException e){log.warn("Marketing refund remains pending; outboxId={}",id);}
        }
    }
}
