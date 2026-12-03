package com.mall4j.cloud.order.vo.app;

import java.time.Instant;
import java.util.List;

public record CheckoutSubmitVO(String tradeId, String paymentGroupId, List<ShopOrder> orders,
                               long payableFee, Instant expiresAt, String status) {
    public record ShopOrder(String orderId, String shopId, long payableFee) { }
}
