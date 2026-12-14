package com.mall4j.cloud.payment.service.checkout;

import java.util.Date;

public record PaymentProviderResult(String status, String currency, Long amount,
                                    String providerTradeNo, Date paidAt, String failureReason) {
    /** Same transport slot is used for the provider refund reference by refund adapters. */
    public String providerRefundNo() { return providerTradeNo; }
}
