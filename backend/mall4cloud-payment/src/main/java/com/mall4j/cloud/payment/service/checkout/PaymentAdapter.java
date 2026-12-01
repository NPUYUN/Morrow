package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;

public interface PaymentAdapter {
    boolean enabled();
    String mode();
    PaymentProviderResult create(CheckoutPaymentAttempt attempt);
    PaymentProviderResult query(CheckoutPaymentAttempt attempt);
    PaymentProviderResult close(CheckoutPaymentAttempt attempt);
    default PaymentProviderResult refund(CheckoutPaymentAttempt attempt, String stableRefundId) {
        return new PaymentProviderResult("UNKNOWN", null, null, null, null, "该支付渠道没有可用退款适配器");
    }
    default PaymentProviderResult queryRefund(CheckoutPaymentAttempt attempt, String stableRefundId) {
        return new PaymentProviderResult("UNKNOWN", null, null, null, null, "该支付渠道没有可用退款查询适配器");
    }
}
