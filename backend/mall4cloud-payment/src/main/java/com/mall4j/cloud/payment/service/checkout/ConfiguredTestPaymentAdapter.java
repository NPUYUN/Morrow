package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Explicit local/test adapter. It never trusts a browser callback. Set
 * MORROW_PAYMENT_ADAPTER=test to enable it; query results are controlled by server config.
 */
@Component
public class ConfiguredTestPaymentAdapter implements PaymentAdapter {
    @Value("${morrow.payment.adapter:disabled}") private String configuredAdapter;
    @Value("${morrow.payment.test-outcome:PENDING}") private String configuredOutcome;
    @Value("${morrow.payment.test-refund-outcome:UNKNOWN}") private String configuredRefundOutcome;
    @Value("${morrow.payment.test-refund-retry-outcome:}") private String configuredRefundRetryOutcome;
    private final ConcurrentMap<String, PartialRefund> partialRefunds = new ConcurrentHashMap<>();

    @Override public boolean enabled() { return "test".equalsIgnoreCase(configuredAdapter); }
    @Override public String mode() { return "TEST"; }
    @Override public boolean supports(String channel, String attemptMode) {
        return enabled() && "ALIPAY".equalsIgnoreCase(channel) && "TEST".equalsIgnoreCase(attemptMode);
    }

    @Override
    public PaymentProviderResult create(CheckoutPaymentAttempt attempt) {
        requireEnabled();
        return new PaymentProviderResult("PENDING", "CNY", null, testTradeNo(attempt), null, null);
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
                paid ? testTradeNo(attempt) : null, paid ? new Date() : null,
                "FAILED".equals(outcome) ? "测试适配器配置为失败" : null);
    }

    @Override
    public PaymentProviderResult close(CheckoutPaymentAttempt attempt) {
        PaymentProviderResult current = query(attempt);
        if ("SUCCEEDED".equals(current.status()) || "FAILED".equals(current.status())
                || "CLOSED".equals(current.status()) || "UNKNOWN".equals(current.status())) return current;
        return new PaymentProviderResult("CLOSED", "CNY", null, null, null, null);
    }

    @Override
    public PaymentProviderResult refund(CheckoutPaymentAttempt attempt, String stableRefundId) {
        requireEnabled();
        return refundOutcome(attempt, stableRefundId);
    }

    @Override
    public PaymentProviderResult queryRefund(CheckoutPaymentAttempt attempt, String stableRefundId) {
        requireEnabled();
        return refundOutcome(attempt, stableRefundId);
    }

    @Override
    public PaymentProviderResult refund(CheckoutPaymentAttempt attempt, String stableRefundId,
                                        long amountFee, String currency) {
        requireEnabled();
        validatePartialRefund(attempt, stableRefundId, amountFee, currency);
        return partialRefunds.compute(stableRefundId, (id, previous) -> {
            if (previous != null && (!previous.attemptId().equals(attempt.getAttemptId())
                    || previous.amountFee() != amountFee || !previous.currency().equals(currency))) {
                throw new IllegalStateException("同一退款编号不能更改支付尝试、金额或币种");
            }
            if (previous != null && !"FAILED".equals(previous.result().status())) return previous;
            String outcome = previous != null && configuredRefundRetryOutcome != null
                    && !configuredRefundRetryOutcome.isBlank() ? configuredRefundRetryOutcome : configuredRefundOutcome;
            return new PartialRefund(attempt.getAttemptId(), amountFee, currency,
                    partialRefundOutcome(stableRefundId, amountFee, currency, outcome));
        }).result();
    }

    @Override
    public PaymentProviderResult queryRefund(CheckoutPaymentAttempt attempt, String stableRefundId,
                                             long amountFee, String currency) {
        requireEnabled();
        validatePartialRefund(attempt, stableRefundId, amountFee, currency);
        PartialRefund stored = partialRefunds.computeIfPresent(stableRefundId, (id, previous) -> {
            if (!previous.attemptId().equals(attempt.getAttemptId()) || previous.amountFee() != amountFee
                    || !previous.currency().equals(currency)
                    || Set.of("SUCCEEDED", "FAILED").contains(previous.result().status())) return previous;
            return new PartialRefund(previous.attemptId(), amountFee, currency,
                    partialRefundOutcome(stableRefundId, amountFee, currency));
        });
        if (stored == null) {
            return new PaymentProviderResult("UNKNOWN", currency, null, null, null,
                    "测试渠道未发现该退款编号；仅查询，不会创建退款");
        }
        if (!stored.attemptId().equals(attempt.getAttemptId()) || stored.amountFee() != amountFee
                || !stored.currency().equals(currency)) {
            return new PaymentProviderResult("UNKNOWN", null, null, null, null,
                    "退款编号对应的支付尝试、金额或币种不一致");
        }
        return stored.result();
    }

    private PaymentProviderResult refundOutcome(CheckoutPaymentAttempt attempt, String stableRefundId) {
        String outcome = normalize(configuredRefundOutcome);
        if (!Set.of("PROCESSING", "SUCCEEDED", "FAILED", "UNKNOWN").contains(outcome)) outcome = "UNKNOWN";
        return new PaymentProviderResult(outcome, "CNY", attempt.getPayableFee(), stableRefundId, null,
                "SUCCEEDED".equals(outcome) ? null : "TEST 退款尚未确认成功");
    }

    private PaymentProviderResult partialRefundOutcome(String stableRefundId, long amountFee, String currency) {
        return partialRefundOutcome(stableRefundId, amountFee, currency, configuredRefundOutcome);
    }

    private PaymentProviderResult partialRefundOutcome(String stableRefundId, long amountFee, String currency, String configured) {
        String outcome = normalize(configured);
        if (!Set.of("PROCESSING", "SUCCEEDED", "FAILED", "UNKNOWN").contains(outcome)) outcome = "UNKNOWN";
        return new PaymentProviderResult(outcome, currency, amountFee, stableRefundId, null,
                "SUCCEEDED".equals(outcome) ? null : "退款结果尚未确认成功");
    }

    private void validatePartialRefund(CheckoutPaymentAttempt attempt, String stableRefundId,
                                       long amountFee, String currency) {
        if (stableRefundId == null || stableRefundId.isBlank() || attempt == null
                || attempt.getAttemptId() == null || amountFee <= 0 || attempt.getPaidFee() == null
                || amountFee > attempt.getPaidFee()
                || !"CNY".equals(currency)) {
            throw new IllegalArgumentException("指定金额退款参数无效");
        }
    }

    private record PartialRefund(String attemptId, long amountFee, String currency,
                                 PaymentProviderResult result) { }

    private String normalize(String value) { return value == null ? "UNKNOWN" : value.trim().toUpperCase(); }
    private String testTradeNo(CheckoutPaymentAttempt attempt) {
        // The legacy pay_info.biz_pay_no column is varchar(36); UUID hex is stable and fits it.
        return attempt.getAttemptId().replace("-", "");
    }
    private void requireEnabled() {
        if (!enabled()) throw new IllegalStateException("未配置支付渠道；本地演示需显式启用 MORROW_PAYMENT_ADAPTER=test");
    }
}
