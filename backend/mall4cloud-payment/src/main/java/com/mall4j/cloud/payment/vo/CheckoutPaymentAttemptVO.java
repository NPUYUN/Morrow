package com.mall4j.cloud.payment.vo;

import java.time.Instant;
import java.util.Map;

public record CheckoutPaymentAttemptVO(String attemptId, String paymentGroupId, String status,
                                       String providerTradeNo, Long paidFee, Instant paidAt, String failureReason,
                                       Map<String, String> action, Instant expiresAt) { }
