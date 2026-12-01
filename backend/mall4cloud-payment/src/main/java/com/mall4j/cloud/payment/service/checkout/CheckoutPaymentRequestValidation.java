package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.dto.StrictPaymentRequest;

import java.util.Map;

public final class CheckoutPaymentRequestValidation {
    private CheckoutPaymentRequestValidation() { }

    public static void rejectUnknownFields(StrictPaymentRequest request) {
        if (request.getUnknownFields().isEmpty()) return;
        throw new CheckoutPaymentException("VALIDATION_FAILED", "请求包含未定义字段",
                Map.of("unknownFields", request.getUnknownFields()));
    }
}
