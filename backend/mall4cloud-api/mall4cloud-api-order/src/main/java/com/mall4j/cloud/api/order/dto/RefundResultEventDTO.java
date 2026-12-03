package com.mall4j.cloud.api.order.dto;

import java.io.Serializable;
import java.time.Instant;

/** Durable, replayable payment result delivered to the order-side aftersale ledger. */
public record RefundResultEventDTO(String eventId, String authorizationId, String businessKey,
                                  String refundId, String status, Long amountFee, String currency,
                                  String channel, String providerRefundId, Long version,
                                  Instant occurredAt, String failureReason) implements Serializable { }
