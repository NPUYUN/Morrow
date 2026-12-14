package com.mall4j.cloud.user.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class PointsPolicyTest {
    private final LocalDate today=LocalDate.of(2026,12,9);

    @Test void beijingSignRewardCyclesOneThroughSevenAndResetsAfterMiss() {
        assertEquals(1,PointsPolicy.nextConsecutiveDays(null,0,today));
        assertEquals(7,PointsPolicy.rewardForConsecutiveDays(7));
        assertEquals(1,PointsPolicy.rewardForConsecutiveDays(8));
        assertEquals(1,PointsPolicy.nextConsecutiveDays(today.minusDays(2),6,today));
        assertEquals(4,PointsPolicy.nextReward(true,today,10,today));
    }

    @Test void todaySignDoesNotAwardAgainAndTomorrowRewardUsesNextStreakDay() {
        assertEquals(4,PointsPolicy.nextReward(true,today,10,today));
        assertEquals(4,PointsPolicy.nextReward(false,today.minusDays(1),10,today));
    }

    @Test void pointCapIsHalfOfPostCouponGoodsAndNeverFreight() {
        assertEquals(13_900,PointsPolicy.maximumDeductiblePoints(27_800));
        assertEquals(0,PointsPolicy.maximumDeductiblePoints(1));
        assertThrows(IllegalArgumentException.class,()->PointsPolicy.maximumDeductiblePoints(-1));
    }

    @Test void invalidStreakIsRejected() {
        assertThrows(IllegalArgumentException.class,()->PointsPolicy.rewardForConsecutiveDays(0));
    }
}
