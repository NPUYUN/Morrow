package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;

public interface PaymentAdapter {
    boolean enabled();
    String mode();
    PaymentProviderResult create(CheckoutPaymentAttempt attempt);
    PaymentProviderResult query(CheckoutPaymentAttempt attempt);
    PaymentProviderResult close(CheckoutPaymentAttempt attempt);
}
