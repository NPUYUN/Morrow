package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.order.dto.app.StrictCheckoutRequest;
import com.mall4j.cloud.order.dto.app.BuyNowQuoteRequest;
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

    public static void validateBuyNow(BuyNowQuoteRequest request) {
        Map<String, String> errors = new java.util.LinkedHashMap<>();
        validatePositiveDecimalId(request.getSkuId(), "skuId", errors);
        validatePositiveDecimalId(request.getAddressId(), "addressId", errors);
        if (request.getCount() == null || request.getCount() < 1 || request.getCount() > 999) {
            errors.put("count", "count 必须是 1 到 999 的 JSON 整数");
        }
        if (!errors.isEmpty()) {
            throw new CheckoutException("VALIDATION_FAILED", "直购报价请求字段无效",
                    new CheckoutErrorData("VALIDATION_FAILED", null, null, null, null,
                            Map.of("fieldErrors", errors)));
        }
    }

    private static void validatePositiveDecimalId(String raw, String field, Map<String, String> errors) {
        if (raw == null || raw.isBlank()) {
            errors.put(field, "必填且必须是正十进制字符串");
            return;
        }
        try {
            if (!raw.matches("[1-9][0-9]{0,18}") || Long.parseLong(raw) <= 0) {
                errors.put(field, "必须是 Long 范围内的正十进制字符串");
            }
        } catch (NumberFormatException ex) {
            errors.put(field, "必须是 Long 范围内的正十进制字符串");
        }
    }
}
