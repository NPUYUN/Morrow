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
        for(Long id:service.dueIds()) {
            try{service.dispatchOne(id);}
            catch(RuntimeException e){log.warn("Marketing refund remains pending; outboxId={}",id);}
        }
    }
}
