package com.mall4j.cloud.payment.vo;

import java.time.Instant;
import java.util.Map;

public record CheckoutPaymentAttemptVO(String attemptId, String paymentGroupId, String status, String channel,
                                       Map<String, String> action, Instant expiresAt, String failureReason,
                                       Long paidFee, Instant paidAt, String mode) { }
