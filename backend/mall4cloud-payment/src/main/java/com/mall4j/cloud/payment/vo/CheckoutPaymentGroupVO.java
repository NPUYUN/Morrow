package com.mall4j.cloud.payment.vo;

import java.time.Instant;
import java.util.List;

public record CheckoutPaymentGroupVO(String paymentGroupId, String status, long payableFee,
                                     String currency, Instant expiresAt, Instant serverTime,
                                     List<Channel> channels, String tradeId, long version, List<String> orderIds) {
    public record Channel(String code, boolean enabled, String mode, String unavailableReason,
                          boolean requiresPaymentPassword) { }
}
