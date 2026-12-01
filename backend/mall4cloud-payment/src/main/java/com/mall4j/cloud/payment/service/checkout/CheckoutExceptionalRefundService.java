package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.model.CheckoutRefundIntent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Set;

/** Persists the stable refund business identity before querying or invoking a provider. */
@Service
public class CheckoutExceptionalRefundService {
    @Autowired private CheckoutRefundIntentLedger ledger;
    @Autowired private PaymentAdapter paymentAdapter;

    public CheckoutRefundIntent refundLatePayment(CheckoutPaymentAttempt attempt) {
        CheckoutRefundIntent intent = ledger.ensure(attempt);
        if (intent == null || "SUCCEEDED".equals(intent.getStatus())) return intent;

        PaymentProviderResult result;
        try {
            result = paymentAdapter.queryRefund(attempt, intent.getRefundId());
        } catch (RuntimeException ex) {
            result = unknown("退款状态查询暂不可用，须使用原退款编号继续查询");
        }
        if (result == null || result.status() == null || Set.of("UNKNOWN", "PROCESSING").contains(result.status())) {
            try { result = paymentAdapter.refund(attempt, intent.getRefundId()); }
            catch (RuntimeException ex) { result = unknown("退款请求结果未知，须使用原退款编号继续查询"); }
        }
        String status = result == null ? "UNKNOWN" : result.status();
        String failure = result == null ? "退款请求结果未知" : result.failureReason();
        if ("SUCCEEDED".equals(status)
                && (!"CNY".equals(result.currency()) || result.amount() == null || !result.amount().equals(intent.getAmountFee()))) {
            status = "UNKNOWN";
            failure = "退款渠道金额或币种与异常支付快照不一致，须人工核验";
        }
        if (!Set.of("PROCESSING", "SUCCEEDED", "FAILED", "UNKNOWN").contains(status)) {
            status = "UNKNOWN";
            failure = "退款渠道返回了未识别状态";
        }
        return ledger.update(intent, status, result == null ? null : result.providerTradeNo(), failure);
    }

    public String status(String attemptId) {
        CheckoutRefundIntent intent = ledger.get(attemptId);
        return intent == null ? null : intent.getStatus();
    }

    private PaymentProviderResult unknown(String reason) {
        return new PaymentProviderResult("UNKNOWN", null, null, null, null, reason);
    }
}
