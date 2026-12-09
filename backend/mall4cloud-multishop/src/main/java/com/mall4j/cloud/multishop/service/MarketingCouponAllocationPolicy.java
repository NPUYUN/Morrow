package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.api.multishop.dto.MarketingCouponLine;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongPredicate;

/** Pure quote-time allocation. Persisted order rows are reallocated by orderItemId under R05 at commit. */
final class MarketingCouponAllocationPolicy {
    private MarketingCouponAllocationPolicy() { }

    static Map<Integer, Long> allocate(long amount, List<MarketingCouponLine> lines, List<Integer> indexes,
                                       LongPredicate eligibleSpu, Map<Integer, Long> previousDiscounts,
                                       boolean allocateAfterPrevious) {
        if (amount < 0 || lines == null || indexes == null || eligibleSpu == null || previousDiscounts == null) {
            throw new IllegalArgumentException("invalid coupon allocation input");
        }
        List<LineBasis> bases = new ArrayList<>();
        long total = 0;
        for (int index : indexes) {
            if (index < 0 || index >= lines.size()) throw new IllegalArgumentException("line index out of range");
            MarketingCouponLine line = lines.get(index);
            if (line == null || line.goodsFee() == null || line.goodsFee() < 0) throw new IllegalArgumentException("invalid line fee");
            if (!eligibleSpu.test(line.spuId())) continue;
            long fee = line.goodsFee();
            if (allocateAfterPrevious) fee = Math.max(0, fee - previousDiscounts.getOrDefault(index, 0L));
            if (fee > 0) {
                bases.add(new LineBasis(index, fee, line.skuId()));
                total = Math.addExact(total, fee);
            }
        }
        if (amount > total) throw new IllegalArgumentException("coupon discount exceeds eligible goods");
        if (amount == 0) return Map.of();

        Map<Integer, Long> result = new HashMap<>();
        List<Remainder> remainders = new ArrayList<>(bases.size());
        long allocated = 0;
        BigInteger divisor = BigInteger.valueOf(total);
        for (LineBasis basis : bases) {
            BigInteger[] split = BigInteger.valueOf(amount).multiply(BigInteger.valueOf(basis.fee())).divideAndRemainder(divisor);
            long floor = split[0].longValueExact();
            result.put(basis.index(), floor);
            allocated = Math.addExact(allocated, floor);
            remainders.add(new Remainder(basis.index(), split[1], basis.skuId()));
        }
        remainders.sort(Comparator.comparing(Remainder::remainder).reversed().thenComparingLong(Remainder::skuId));
        for (int i = 0; i < amount - allocated; i++) {
            int index = remainders.get(i).index();
            result.put(index, Math.addExact(result.get(index), 1));
        }
        return Map.copyOf(result);
    }

    private record LineBasis(int index, long fee, long skuId) { }
    private record Remainder(int index, BigInteger remainder, long skuId) { }
}
