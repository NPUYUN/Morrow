package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.model.AftersaleEventEntity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AftersaleReviewDeadlineSchedulerTest {
    @Test void competingDeadlineWorkersRecordOneEscalationAndNeverAuthorizeARefund(){
        AftersaleMapper mapper=mock(AftersaleMapper.class);
        when(mapper.overdueMerchantReviews(100)).thenReturn(List.of(900L));
        when(mapper.moveOverdueToPlatform(900L)).thenReturn(1,0);
        when(mapper.insertEvent(any(AftersaleEventEntity.class))).thenReturn(1);
        AftersaleReviewDeadlineScheduler worker=new AftersaleReviewDeadlineScheduler(mapper);

        worker.moveExpiredReviews();worker.moveExpiredReviews();

        verify(mapper,times(1)).insertEvent(argThat(event->event.getAftersaleId()==900L
                &&"REVIEW_DEADLINE_EXPIRED".equals(event.getCode())));
        verify(mapper,never()).insertRefundAuthorization(any());
        verify(mapper,never()).insertRefundOutbox(any());
    }
}
