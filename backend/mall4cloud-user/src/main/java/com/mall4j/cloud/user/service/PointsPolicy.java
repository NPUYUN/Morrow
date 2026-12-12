package com.mall4j.cloud.user.service;

import java.time.LocalDate;

/** Pure R08 calculations shared by the points ledger and focused unit tests. */
public final class PointsPolicy {
    private PointsPolicy() { }

    public static int nextConsecutiveDays(LocalDate previousSignDate, int previousDays, LocalDate today) {
        if (previousSignDate != null && previousSignDate.equals(today.minusDays(1))) {
            return Math.max(0, previousDays) + 1;
        }
        return 1;
    }

    public static int rewardForConsecutiveDays(int consecutiveDays) {
        if (consecutiveDays < 1) throw new IllegalArgumentException("consecutiveDays must be positive");
        return ((consecutiveDays - 1) % 7) + 1;
    }

    public static int nextReward(boolean signedToday, LocalDate previousSignDate, int previousDays, LocalDate today) {
        if (signedToday) return rewardForConsecutiveDays(Math.max(1, previousDays + 1));
        int nextDay = nextConsecutiveDays(previousSignDate, previousDays, today);
        return rewardForConsecutiveDays(nextDay);
    }

    /** 100 points buy 100 fen; the R08 50 percent cap is measured on post-coupon goods only. */
    public static long maximumDeductiblePoints(long postCouponGoodsFee) {
        if (postCouponGoodsFee < 0) throw new IllegalArgumentException("goods fee cannot be negative");
        return postCouponGoodsFee / 2;
    }
}
