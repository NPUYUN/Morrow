package com.mall4j.cloud.payment.service.checkout;

import java.util.Map;

public class CheckoutPaymentException extends RuntimeException {
    private final String reason;
    private final Map<String, Object> details;

    public CheckoutPaymentException(String reason, String message) { this(reason, message, Map.of()); }
    public CheckoutPaymentException(String reason, String message, Map<String, Object> details) {
        super(message);
        this.reason = reason;
        this.details = details;
    }
    public String getReason() { return reason; }
    public Map<String, Object> getDetails() { return details; }
}
