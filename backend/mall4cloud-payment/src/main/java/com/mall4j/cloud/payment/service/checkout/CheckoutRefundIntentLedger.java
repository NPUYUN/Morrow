package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.mapper.AftersaleRefundMapper;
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
    @Autowired private AftersaleRefundMapper aftersaleRefundMapper;
    private final SecureRandom random = new SecureRandom();

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public CheckoutRefundIntent ensure(CheckoutPaymentAttempt attempt) {
        if (attempt == null || attempt.getAttemptId() == null) {
            throw new CheckoutPaymentException("PAYMENT_ATTEMPT_NOT_FOUND", "原支付尝试不存在");
        }
        CheckoutPaymentAttempt locked = mapper.lockByIdInternal(attempt.getAttemptId());
        if (locked == null || !"SUCCEEDED".equals(locked.getStatus()) || !"CNY".equals(locked.getCurrency())
                || locked.getPaidFee() == null || locked.getPayableFee() == null
                || !locked.getPaidFee().equals(locked.getPayableFee()) || locked.getPaidFee() <= 0) {
            throw new CheckoutPaymentException("PAYMENT_RESULT_CONFLICT", "异常退款必须绑定已确认的原支付尝试");
        }
        CheckoutRefundIntent intent = mapper.getRefundByAttempt(locked.getAttemptId());
        if (intent != null) return intent;
        if (aftersaleRefundMapper != null && aftersaleRefundMapper.sumReservedByAttempt(locked.getAttemptId()) > 0) {
            throw new CheckoutPaymentException("PAYMENT_RESULT_CONFLICT", "该支付尝试已有普通售后退款额度预留，拒绝重复全额异常退款");
        }
        for (int retry = 0; retry < 5; retry++) {
            CheckoutRefundIntent candidate = new CheckoutRefundIntent();
            long numericId = random.nextLong() & Long.MAX_VALUE;
            if (numericId == 0) continue;
            candidate.setRefundId(Long.toString(numericId));
            candidate.setAttemptId(locked.getAttemptId());
            candidate.setPaymentGroupId(locked.getPaymentGroupId());
            candidate.setUserId(locked.getUserId());
            candidate.setBusinessKey("late-payment:" + locked.getAttemptId());
            candidate.setAmountFee(locked.getPayableFee());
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
