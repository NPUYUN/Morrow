package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.api.user.feign.PointsFeignClient;
import com.mall4j.cloud.order.mapper.MarketingSettlementMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.Mockito.*;

class MarketingSettlementServiceTest {
    @Test
    void defaultDisabledSettlementDoesNotIssueRewardsOrCallNewServicesForCashPayments() {
        var mapper = mock(MarketingSettlementMapper.class);
        var points = mock(PointsFeignClient.class);
        var coupons = mock(CouponFeignClient.class);
        var service = new MarketingSettlementService(mapper, points, coupons);

        service.confirmPaid(List.of(101L));

        verifyNoInteractions(mapper, points, coupons);
    }
}
