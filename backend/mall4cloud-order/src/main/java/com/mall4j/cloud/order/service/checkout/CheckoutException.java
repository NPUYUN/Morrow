package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.order.vo.app.CheckoutErrorData;

public class CheckoutException extends RuntimeException {
    private final String reason;
    private final CheckoutErrorData data;

    public CheckoutException(String reason, String message) {
        this(reason, message, new CheckoutErrorData(reason, null, null, null, null, null));
    }

    public CheckoutException(String reason, String message, CheckoutErrorData data) {
        super(message);
        this.reason = reason;
        this.data = data;
    }

    public String getReason() { return reason; }
    public CheckoutErrorData getData() { return data; }
}
