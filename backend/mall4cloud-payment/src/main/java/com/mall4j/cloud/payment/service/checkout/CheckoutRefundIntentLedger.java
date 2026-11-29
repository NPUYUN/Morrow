package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.model.CheckoutRefundIntent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.security.SecureRandom;

/** The intent commits independently before a provider is contacted. */
@Service
public class CheckoutRefundIntentLedger {
    @Autowired private CheckoutPaymentAttemptMapper mapper;
    private final SecureRandom random = new SecureRandom();

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public CheckoutRefundIntent ensure(CheckoutPaymentAttempt attempt) {
        CheckoutRefundIntent intent = mapper.getRefundByAttempt(attempt.getAttemptId());
        if (intent != null) return intent;
        for (int retry = 0; retry < 5; retry++) {
            CheckoutRefundIntent candidate = new CheckoutRefundIntent();
            long numericId = random.nextLong() & Long.MAX_VALUE;
            if (numericId == 0) continue;
            candidate.setRefundId(Long.toString(numericId));
            candidate.setAttemptId(attempt.getAttemptId());
            candidate.setPaymentGroupId(attempt.getPaymentGroupId());
            candidate.setUserId(attempt.getUserId());
            candidate.setBusinessKey("late-payment:" + attempt.getAttemptId());
            candidate.setAmountFee(attempt.getPayableFee());
            candidate.setCurrency("CNY");
            if (mapper.insertRefundIgnore(candidate) == 1) return candidate;
            CheckoutRefundIntent raced = mapper.getRefundByAttempt(attempt.getAttemptId());
            if (raced != null) return raced;
        }
        throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "异常退款编号暂未分配，请使用同一支付尝试重试");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public CheckoutRefundIntent update(CheckoutRefundIntent intent, String status, String providerRefundId, String failureReason) {
        mapper.updateRefundResult(intent.getRefundId(), status, providerRefundId, failureReason);
        CheckoutRefundIntent stored = mapper.getRefundByAttempt(intent.getAttemptId());
        if (stored == null) {
            throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "退款结果正在恢复，请使用原退款编号继续查询");
        }
        return stored;
    }

    public CheckoutRefundIntent get(String attemptId) { return mapper.getRefundByAttempt(attemptId); }
}
