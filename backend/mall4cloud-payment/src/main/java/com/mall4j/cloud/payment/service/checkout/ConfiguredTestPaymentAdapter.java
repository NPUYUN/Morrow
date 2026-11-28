package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.Set;

/**
 * Explicit local/test adapter. It never trusts a browser callback. Set
 * MORROW_PAYMENT_ADAPTER=test to enable it; query results are controlled by server config.
 */
@Component
public class ConfiguredTestPaymentAdapter implements PaymentAdapter {
    @Value("${morrow.payment.adapter:disabled}") private String configuredAdapter;
    @Value("${morrow.payment.test-outcome:PENDING}") private String configuredOutcome;

    @Override public boolean enabled() { return "test".equalsIgnoreCase(configuredAdapter); }
    @Override public String mode() { return "TEST"; }

    @Override
    public PaymentProviderResult create(CheckoutPaymentAttempt attempt) {
        requireEnabled();
        return new PaymentProviderResult("PENDING", "CNY", null, "test-" + attempt.getAttemptId(), null, null);
    }

    @Override
    public PaymentProviderResult query(CheckoutPaymentAttempt attempt) {
        requireEnabled();
        String outcome = normalize(configuredOutcome);
        if (!Set.of("PENDING", "PROCESSING", "UNKNOWN", "FAILED", "CLOSED", "SUCCEEDED").contains(outcome)) {
            outcome = "UNKNOWN";
        }
        boolean paid = "SUCCEEDED".equals(outcome);
        return new PaymentProviderResult(outcome, "CNY", paid ? attempt.getPayableFee() : null,
                paid ? "test-" + attempt.getAttemptId() : null, paid ? new Date() : null,
                "FAILED".equals(outcome) ? "测试适配器配置为失败" : null);
    }

    @Override
    public PaymentProviderResult close(CheckoutPaymentAttempt attempt) {
        PaymentProviderResult current = query(attempt);
        if ("SUCCEEDED".equals(current.status()) || "FAILED".equals(current.status())
                || "CLOSED".equals(current.status()) || "UNKNOWN".equals(current.status())) return current;
        return new PaymentProviderResult("CLOSED", "CNY", null, null, null, null);
    }

    private String normalize(String value) { return value == null ? "UNKNOWN" : value.trim().toUpperCase(); }
    private void requireEnabled() {
        if (!enabled()) throw new IllegalStateException("未配置支付渠道；本地演示需显式启用 MORROW_PAYMENT_ADAPTER=test");
    }
}
