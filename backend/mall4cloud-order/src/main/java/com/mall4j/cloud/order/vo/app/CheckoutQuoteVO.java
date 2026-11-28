package com.mall4j.cloud.order.vo.app;

import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record CheckoutQuoteVO(
        String quoteId,
        String submitToken,
        Instant expiresAt,
        List<CheckoutQuoteSnapshot.Shop> shops,
        long goodsFee,
        long discountFee,
        long pointsFee,
        long freightFee,
        long payableFee,
        List<Object> availableCoupons,
        long availablePoints,
        Map<String, String> remarksByShop,
        Map<String, Object> invoice) { }
