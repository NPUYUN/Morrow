package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.api.multishop.dto.MarketingCouponLine;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MarketingCouponAllocationPolicyTest {
    private static MarketingCouponLine line(long spu, long sku, long fee) {
        return new MarketingCouponLine(1L, spu, sku, 1, fee);
    }

    @Test void largestRemainderIsExactAndStableForEqualSkuBasis() {
        List<MarketingCouponLine> lines = List.of(line(10, 22, 100), line(10, 11, 100), line(20, 33, 500));
        Map<Integer,Long> allocated = MarketingCouponAllocationPolicy.allocate(5, lines, List.of(0,1,2),
                spu -> spu == 10, Map.of(), false);
        assertEquals(5, allocated.values().stream().mapToLong(Long::longValue).sum());
        assertEquals(2L, allocated.get(0));
        assertEquals(3L, allocated.get(1));
        assertFalse(allocated.containsKey(2));
    }

    @Test void platformBasisUsesShopCouponAdjustedEligibleGoodsOnly() {
        List<MarketingCouponLine> lines = List.of(line(10, 1, 100), line(20, 2, 300));
        Map<Integer,Long> shopDiscount = Map.of(0, 80L);
        Map<Integer,Long> allocated = MarketingCouponAllocationPolicy.allocate(110, lines, List.of(0,1),
                spu -> true, shopDiscount, true);
        assertEquals(110, allocated.values().stream().mapToLong(Long::longValue).sum());
        assertEquals(7L, allocated.get(0));
        assertEquals(103L, allocated.get(1));
    }

    @Test void discountCannotExceedEligibleGoodsOrTouchFreight() {
        List<MarketingCouponLine> lines = List.of(line(10, 1, 100), line(20, 2, 50));
        assertThrows(IllegalArgumentException.class, () -> MarketingCouponAllocationPolicy.allocate(101, lines,
                List.of(0,1), spu -> spu == 10, Map.of(), false));
        assertEquals(Map.of(), MarketingCouponAllocationPolicy.allocate(0, lines, List.of(0,1), spu -> true,
                Map.of(), false));
    }
}
