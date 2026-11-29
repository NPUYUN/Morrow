package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.order.dto.app.StrictCheckoutRequest;
import com.mall4j.cloud.order.vo.app.CheckoutErrorData;

import java.util.Map;

public final class CheckoutRequestValidation {
    private CheckoutRequestValidation() { }

    public static void rejectUnknownFields(StrictCheckoutRequest request) {
        if (request.getUnknownFields().isEmpty()) return;
        throw new CheckoutException("VALIDATION_FAILED", "请求包含未定义字段",
                new CheckoutErrorData("VALIDATION_FAILED", null, null, null, null,
                        Map.of("unknownFields", request.getUnknownFields())));
    }
}
