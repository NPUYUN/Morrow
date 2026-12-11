package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.model.AftersaleEventEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import java.time.Clock;
import java.util.Date;
import java.util.List;

/** Moves expired reviews to platform handling only; this job never creates a refund. */
@Component
public class AftersaleReviewDeadlineScheduler {
    @org.springframework.beans.factory.annotation.Autowired private ConsumerMessageOutbox consumerMessages;
    private final AftersaleMapper mapper;
    private final Clock clock;
    @Autowired
    public AftersaleReviewDeadlineScheduler(AftersaleMapper mapper){this(mapper,Clock.systemUTC());}
    AftersaleReviewDeadlineScheduler(AftersaleMapper mapper,Clock clock){this.mapper=mapper;this.clock=clock;}
    @Scheduled(fixedDelay=30000)
    @Transactional(rollbackFor=Exception.class)
    public void moveExpiredReviews(){
        // reviewDeadline is written as java.util.Date through the JDBC session timezone.
        // Bind one application-clock cutoff through that same type handler for both reads and CAS.
        Date now=Date.from(clock.instant());
        List<Long> ids=mapper.overdueMerchantReviews(100,now);
        if(ids==null)return;
        for(Long id:ids){
            if(id==null||mapper.moveOverdueToPlatform(id,now)!=1)continue;
            AftersaleEventEntity event=new AftersaleEventEntity();event.setAftersaleId(id);event.setCode("REVIEW_DEADLINE_EXPIRED");
            event.setTitle("审核超时，已转平台处理");event.setContent("商家未在48小时内完成审核；系统未自动退款");event.setActorType("SYSTEM");
            if(mapper.insertEvent(event)!=1)throw new IllegalStateException("cannot persist aftersale timeout event");
            consumerMessages.aftersale(event.getEventId());
        }
    }
}
