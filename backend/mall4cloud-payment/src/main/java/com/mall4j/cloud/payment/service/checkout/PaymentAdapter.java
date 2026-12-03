package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;

public interface PaymentAdapter {
    boolean enabled();
    String mode();
    default boolean supports(String channel, String attemptMode) { return false; }
    PaymentProviderResult create(CheckoutPaymentAttempt attempt);
    PaymentProviderResult query(CheckoutPaymentAttempt attempt);
    PaymentProviderResult close(CheckoutPaymentAttempt attempt);
    default PaymentProviderResult refund(CheckoutPaymentAttempt attempt, String stableRefundId) {
        return new PaymentProviderResult("UNKNOWN", null, null, null, null, "该支付渠道没有可用退款适配器");
    }
    default PaymentProviderResult queryRefund(CheckoutPaymentAttempt attempt, String stableRefundId) {
        return new PaymentProviderResult("UNKNOWN", null, null, null, null, "该支付渠道没有可用退款查询适配器");
    }

    /**
     * Explicit amount refund contract. The default fails closed: a legacy whole-attempt
     * adapter must never be used for an aftersale partial refund.
     */
    default PaymentProviderResult refund(CheckoutPaymentAttempt attempt, String stableRefundId,
                                         long amountFee, String currency) {
        return new PaymentProviderResult("UNKNOWN", currency, null, null, null,
                "该支付渠道未实现指定金额退款，未发送退款请求");
    }

    /** Query exactly the original amount refund; implementations must not create a refund here. */
    default PaymentProviderResult queryRefund(CheckoutPaymentAttempt attempt, String stableRefundId,
                                              long amountFee, String currency) {
        return new PaymentProviderResult("UNKNOWN", currency, null, null, null,
                "该支付渠道未实现指定金额退款查询");
    }
}
