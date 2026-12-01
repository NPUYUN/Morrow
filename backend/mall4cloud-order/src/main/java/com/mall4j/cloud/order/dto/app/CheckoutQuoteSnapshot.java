package com.mall4j.cloud.order.dto.app;

import java.util.List;
import java.util.Map;

public record CheckoutQuoteSnapshot(
        String quoteId,
        String submitToken,
        String addressId,
        List<String> cartItemIds,
        List<Shop> shops,
        long goodsFee,
        long discountFee,
        long pointsFee,
        long freightFee,
        long payableFee,
        List<Object> availableCoupons,
        long availablePoints,
        Map<String, String> remarksByShop,
        Map<String, Object> invoice,
        String quoteType,
        String sourcePaymentGroupId,
        List<String> sourceOrderIds,
        Long replacementPaymentDeadlineEpochMs) {

    public record Shop(String shopId, String shopName, List<Item> items, long goodsFee,
                       long discountFee, long pointsFee, long freightFee, long payableFee) { }
    public record Item(String cartItemId, String spuId, String skuId, String name, String skuName,
                       String imageUrl, int count, long unitPriceFee, long itemTotalFee,
                       Integer availableStock, String priceSource) { }
}
