package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.api.user.feign.PointsFeignClient;
import com.mall4j.cloud.order.mapper.MarketingSettlementMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.model.MarketingPaymentFacts;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.Mockito.*;

class MarketingSettlementServiceTest {
    @Test
    void defaultDisabledSettlementDoesNotIssueRewardsOrCallNewServicesForCashPayments() {
        var mapper = mock(MarketingSettlementMapper.class);
        var points = mock(PointsFeignClient.class);
        var coupons = mock(CouponFeignClient.class);
        var service = new MarketingSettlementService(mapper, points, coupons);
        var commercial = mock(CommercialSettlementService.class);
        ReflectionTestUtils.setField(service, "commercialSettlement", commercial);

        service.confirmPaid(List.of(101L));

        verifyNoInteractions(mapper, points, coupons);
        verify(commercial).hasActivity(List.of(101L));
        verify(commercial, never()).consume(anyList());
    }

    @Test
    void disablingNewMarketingTransactionsDoesNotDiscardAnAlreadyPaidMarketingObligation() {
        var mapper=mock(MarketingSettlementMapper.class);var points=mock(PointsFeignClient.class);
        var coupons=mock(CouponFeignClient.class);var outbox=mock(MarketingRefundOutboxService.class);
        var service=new MarketingSettlementService(mapper,points,coupons);ReflectionTestUtils.setField(service,"refundOutbox",outbox);
        var commercial=mock(CommercialSettlementService.class);ReflectionTestUtils.setField(service,"commercialSettlement",commercial);
        when(outbox.requiresPaidSettlement(List.of(101L))).thenReturn(true);
        var facts=new MarketingPaymentFacts();facts.setUserId(7L);facts.setPaymentGroupId("group");facts.setSettlementAttemptId("attempt");
        when(mapper.getPaidGroupForOrders(List.of(101L),1)).thenReturn(facts);when(mapper.sumPaidGoodsFee(List.of(101L))).thenReturn(200L);
        when(outbox.paidRights(7,"group")).thenReturn(new MarketingRefundOutboxService.PaidRights(10,1));
        when(points.confirmPaid(any())).thenReturn(ServerResponseEntity.success(Map.of("status","CONSUMED")));
        when(coupons.confirmPaid(any())).thenReturn(ServerResponseEntity.success(Map.of("status","USED")));
        when(points.grant(any())).thenReturn(ServerResponseEntity.success(Map.of("delta",2L)));
        service.confirmPaid(List.of(101L));
        verify(commercial).consume(List.of(101L));
        var sequence=inOrder(outbox,points,coupons);
        sequence.verify(outbox).beginPaid(7,"group",200);sequence.verify(outbox).paidRights(7,"group");
        sequence.verify(points).confirmPaid(any());sequence.verify(coupons).confirmPaid(any());sequence.verify(points).grant(any());
        sequence.verify(outbox).completePaid(7,"group");
    }
}
