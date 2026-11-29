package com.mall4j.cloud.payment.dto;

import java.time.Instant;

public record NormalizedPaymentEvent(String eventId, String channel, String providerTradeId,
                                     String paymentGroupId, String attemptId, String status,
                                     Long amountFee, String currency, Instant occurredAt, String mode) { }
