package com.mall4j.cloud.payment.dto;

import java.time.Instant;

public record NormalizedRefundEvent(String eventId, String refundId, String providerRefundId,
                                    String status, Long amountFee, String currency, Instant occurredAt) { }
