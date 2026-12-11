package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.order.vo.app.CheckoutErrorData;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Maps internal checkout outcomes to the public v1 error vocabulary. */
public final class CheckoutPublicErrorCode {
    private CheckoutPublicErrorCode() { }

    public static String normalize(String code) {
        if (code == null) return "A00005";
        return switch (code) {
            case "CHECKOUT_INTERNAL_ERROR" -> "SERVICE_UNAVAILABLE";
            case "CART_ITEM_INVALID", "AMOUNT_OVERFLOW", "INVALID_POINTS", "UNKNOWN_FIELD",
                    "COUPON_SELECTION_CONFLICT", "INVALID_QUOTE_TYPE", "IDEMPOTENCY_KEY_REQUIRED",
                    "VALIDATION_ERROR", "NOT_CONFIGURED", "INVOICE_FIELD_INVALID", "INVOICE_TYPE_INVALID", "INVOICE_INVALID" -> "VALIDATION_FAILED";
            case "QUOTE_NOT_FOUND", "PAYMENT_GROUP_NOT_FOUND", "SUBMISSION_NOT_FOUND" -> "NOT_FOUND";
            case "QUOTE_ALREADY_SUBMITTED" -> "IDEMPOTENCY_CONFLICT";
            case "ORDER_PAYED" -> "ORDER_ALREADY_PAID";
            case "ORDER_NOT_PAYABLE", "PAYMENT_GROUP_CLOSED" -> "ORDER_STATE_CONFLICT";
            case "REQUEST_IN_PROGRESS", "PAYMENT_RESULT_UNKNOWN" -> "PAYMENT_IN_PROGRESS";
            default -> code;
        };
    }

    public static List<String> fieldErrors(CheckoutErrorData data) {
        if (data == null || data.details() == null) return List.of();
        Object explicit = data.details().get("fieldErrors");
        if (explicit instanceof Map<?, ?> fields) {
            List<String> messages = new ArrayList<>();
            fields.forEach((field, message) -> {
                if (field instanceof String name && message instanceof String text) messages.add(name + ":" + text);
            });
            return List.copyOf(messages);
        }
        Object unknown = data.details().get("unknownFields");
        if (unknown instanceof List<?> fields) {
            return fields.stream().filter(String.class::isInstance).map(String.class::cast)
                    .map(name -> name + ":不支持此请求字段").toList();
        }
        return List.of();
    }
}
