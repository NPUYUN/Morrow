package com.mall4j.cloud.payment.service.checkout;

/** Maps internal payment outcomes to the public v1 error vocabulary. */
public final class CheckoutPaymentPublicErrorCode {
    private CheckoutPaymentPublicErrorCode() { }

    public static String normalize(String code) {
        if (code == null) return "A00005";
        return switch (code) {
            case "INVALID_REQUEST", "IDEMPOTENCY_KEY_REQUIRED" -> "VALIDATION_FAILED";
            case "PAYMENT_GROUP_NOT_FOUND", "PAYMENT_ATTEMPT_NOT_FOUND" -> "NOT_FOUND";
            case "PAYMENT_AMOUNT_MISMATCH" -> "CALLBACK_AMOUNT_MISMATCH";
            case "PAYMENT_CURRENCY_UNSUPPORTED" -> "PAYMENT_CHANNEL_UNAVAILABLE";
            case "PAYMENT_GROUP_CLOSED", "PAYMENT_RESULT_CONFLICT" -> "ORDER_STATE_CONFLICT";
            default -> code;
        };
    }
}
