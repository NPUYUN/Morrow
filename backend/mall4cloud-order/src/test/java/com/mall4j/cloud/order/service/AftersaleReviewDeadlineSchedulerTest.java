package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.model.AftersaleEventEntity;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AftersaleReviewDeadlineSchedulerTest {
    @Test void competingDeadlineWorkersRecordOneEscalationAndNeverAuthorizeARefund(){
        AftersaleMapper mapper=mock(AftersaleMapper.class);
        Instant instant=Instant.parse("2026-12-10T05:00:00.123Z");Date cutoff=Date.from(instant);
        when(mapper.overdueMerchantReviews(100,cutoff)).thenReturn(List.of(900L));
        when(mapper.moveOverdueToPlatform(900L,cutoff)).thenReturn(1,0);
        when(mapper.insertEvent(any(AftersaleEventEntity.class))).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(event.getAftersaleId()+1000);return 1;});
        AftersaleReviewDeadlineScheduler worker=new AftersaleReviewDeadlineScheduler(mapper,Clock.fixed(instant,ZoneOffset.UTC));
        var messages=mock(ConsumerMessageOutbox.class);org.springframework.test.util.ReflectionTestUtils.setField(worker,"consumerMessages",messages);

        worker.moveExpiredReviews();worker.moveExpiredReviews();

        verify(mapper,times(1)).insertEvent(argThat(event->event.getAftersaleId()==900L
                &&"REVIEW_DEADLINE_EXPIRED".equals(event.getCode())));
        verify(mapper,never()).insertRefundAuthorization(any());
        verify(mapper,never()).insertRefundOutbox(any());
        verify(messages).aftersale(1900L);
    }

    @Test void reviewDeadlineIsNotDueOneMillisecondBeforeTheDeadline(){
        AftersaleMapper mapper=mock(AftersaleMapper.class);
        Instant deadline=Instant.parse("2026-12-10T05:00:00.123Z");
        Date cutoff=Date.from(deadline.minusMillis(1));
        when(mapper.overdueMerchantReviews(100,cutoff)).thenReturn(List.of());
        new AftersaleReviewDeadlineScheduler(mapper,Clock.fixed(cutoff.toInstant(),ZoneOffset.ofHours(8))).moveExpiredReviews();
        verify(mapper).overdueMerchantReviews(100,cutoff);
        verify(mapper,never()).moveOverdueToPlatform(anyLong(),any(Date.class));
        verify(mapper,never()).insertEvent(any());
    }

    @Test void exactDeadlineAndEarlierRowsUseOneMillisecondCutoffForSelectionAndEveryCas(){
        AftersaleMapper mapper=mock(AftersaleMapper.class);Clock clock=mock(Clock.class);
        Instant deadline=Instant.parse("2026-12-10T05:00:00.123456789Z");
        when(clock.instant()).thenReturn(deadline,deadline.plusSeconds(60));
        Date cutoff=Date.from(deadline);
        Map<Long,Date> deadlines=Map.of(899L,new Date(cutoff.getTime()-1),900L,new Date(cutoff.getTime()),901L,new Date(cutoff.getTime()+1));
        when(mapper.overdueMerchantReviews(eq(100),any(Date.class))).thenAnswer(call->{
            Date now=call.getArgument(1);
            return deadlines.entrySet().stream().filter(e->!e.getValue().after(now)).map(Map.Entry::getKey).sorted().toList();
        });
        when(mapper.moveOverdueToPlatform(anyLong(),any(Date.class))).thenReturn(1);
        when(mapper.insertEvent(any())).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(event.getAftersaleId()+1000);return 1;});
        var messages=mock(ConsumerMessageOutbox.class);var worker=new AftersaleReviewDeadlineScheduler(mapper,clock);
        org.springframework.test.util.ReflectionTestUtils.setField(worker,"consumerMessages",messages);worker.moveExpiredReviews();
        var capture=org.mockito.ArgumentCaptor.forClass(Date.class);
        verify(mapper).overdueMerchantReviews(eq(100),capture.capture());
        assertEquals(cutoff,capture.getValue());
        assertEquals(123,capture.getValue().toInstant().getNano()/1_000_000);
        verify(mapper).moveOverdueToPlatform(eq(899L),same(capture.getValue()));
        verify(mapper).moveOverdueToPlatform(eq(900L),same(capture.getValue()));
        verify(mapper,never()).moveOverdueToPlatform(eq(901L),any(Date.class));
        verify(clock,times(1)).instant();verify(mapper,times(2)).insertEvent(any());
        verify(mapper,never()).insertRefundAuthorization(any());verify(mapper,never()).insertRefundOutbox(any());
        verify(messages).aftersale(1899L);verify(messages).aftersale(1900L);
    }
}
