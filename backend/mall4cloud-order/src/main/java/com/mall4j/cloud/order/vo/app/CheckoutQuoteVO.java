package com.mall4j.cloud.order.vo.app;

import java.time.Instant;
import java.util.List;

public record CheckoutQuoteVO(
        String quoteId,
        Instant createdAt,
        Instant expiresAt,
        Instant serverTime,
        List<Shop> shops,
        long goodsFee,
        long discountFee,
        long pointsFee,
        long freightFee,
        long payableFee,
        List<Object> availableCoupons,
        long availablePoints,
        long pointsUsed,
        List<Allocation> allocations,
        String replacementOf) {
    public record Shop(String shopId, String shopName, List<Item> items, long goodsFee, long discountFee,
                       long pointsFee, long freightFee, long payableFee) { }
    public record Item(String skuId, String name, String skuName, int count, long unitPriceFee,
                       long itemTotalFee, String imgUrl, Integer availableStock, String priceSource) { }
    public record Allocation(String orderItemId, String skuId, long goodsFee, long shopCouponFee,
                             long platformCouponFee, long pointsFee, long payableGoodsFee, long rewardPoints) { }
}
