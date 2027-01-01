package com.mall4j.cloud.payment.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.order.dto.RefundResultEventDTO;
import com.mall4j.cloud.payment.mapper.AftersaleRefundMapper;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.AftersaleRefund;
import com.mall4j.cloud.payment.model.AftersaleRefundOutbox;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import io.seata.core.context.RootContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;

/** Durable financial reservation and status/outbox transactions for ordinary aftersale refunds. */
@Service
public class AftersaleRefundLedger {
    @Autowired private AftersaleRefundMapper mapper;
    @Autowired private CheckoutPaymentAttemptMapper attemptMapper;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ApplicationEventPublisher events;

    public record ResultReady() {}

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public Reservation reserve(AftersaleRefund candidate) {
        CheckoutPaymentAttempt attempt = attemptMapper.lockByIdInternal(candidate.getAttemptId());
        if (attempt == null || !Objects.equals(attempt.getUserId(), candidate.getUserId())
                || !Objects.equals(attempt.getPaymentGroupId(), candidate.getPaymentGroupId())
                || !"SUCCEEDED".equals(attempt.getStatus()) || !"CNY".equals(attempt.getCurrency())
                || attempt.getPaidFee() == null || attempt.getPaidFee() <= 0
                || !Objects.equals(attempt.getPaidFee(), attempt.getPayableFee())) {
            throw new CheckoutPaymentException("REFUND_EXCEEDS_PAID", "原支付尝试尚无一致的已确认实收，不能创建退款");
        }

        AftersaleRefund existing = mapper.getByBusinessKey(candidate.getBusinessKey());
        if (existing != null) return existing(existing, candidate);

        long attemptReserved = mapper.sumReservedByAttempt(candidate.getAttemptId());
        long childReserved = mapper.sumReservedByOrder(candidate.getAttemptId(), candidate.getOrderId());
        long attemptAfter;
        long childAfter;
        try {
            attemptAfter = Math.addExact(attemptReserved, candidate.getAmountFee());
            childAfter = Math.addExact(childReserved, candidate.getAmountFee());
        } catch (ArithmeticException ex) {
            throw new CheckoutPaymentException("REFUND_EXCEEDS_PAID", "累计退款金额溢出，已拒绝退款");
        }
        if (attemptAfter > attempt.getPaidFee() || childAfter > candidate.getOrderPayableFee()) {
            throw new CheckoutPaymentException("REFUND_EXCEEDS_PAID", "退款金额超过该订单或原支付尝试的可退实收额度");
        }

        try {
            if (mapper.insert(candidate) != 1) {
                AftersaleRefund raced = mapper.getByBusinessKey(candidate.getBusinessKey());
                if (raced == null) throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "退款意图正在登记，请使用原业务键恢复");
                return existing(raced, candidate);
            }
        } catch (DuplicateKeyException ex) {
            AftersaleRefund raced = mapper.getByBusinessKey(candidate.getBusinessKey());
            if (raced == null) throw ex;
            return existing(raced, candidate);
        }

        AftersaleRefund stored = mapper.getByBusinessKey(candidate.getBusinessKey());
        if (stored == null) throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "退款意图已预留，结果正在恢复");
        insertEvent(stored, "PROCESSING", null);
        return new Reservation(stored, true);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public AftersaleRefund transition(String refundId, String nextStatus, String providerRefundId,
                                      String failureReason, boolean explicitRetry) {
        AftersaleRefund current = mapper.lockByRefundId(refundId);
        if (current == null) throw notFound();
        if (current.getProviderRefundId() != null && providerRefundId != null
                && !Objects.equals(current.getProviderRefundId(), providerRefundId)) {
            throw new CheckoutPaymentException("CALLBACK_AMOUNT_MISMATCH", "退款结果的渠道退款号与原退款单不匹配");
        }
        String reference = providerRefundId == null ? current.getProviderRefundId() : providerRefundId;
        if ("SUCCEEDED".equals(current.getStatus())) return current;
        if (Objects.equals(current.getStatus(), nextStatus)) {
            mapper.recordSameStatusEvidence(refundId, current.getVersion(), nextStatus, reference, safeReason(failureReason));
            AftersaleRefund latest = mapper.getByRefundId(refundId);
            return latest == null ? current : latest;
        }
        if ("FAILED".equals(current.getStatus()) && !explicitRetry && !"SUCCEEDED".equals(nextStatus)) return current;
        if (!validTransition(nextStatus)) throw new CheckoutPaymentException("PAYMENT_RESULT_CONFLICT", "退款结果状态无效");
        if (current.getVersion() == null || current.getVersion() >= Integer.MAX_VALUE) {
            throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "退款单版本达到上限，需人工核验");
        }
        if (mapper.updateStatus(refundId, current.getVersion(), nextStatus, reference, safeReason(failureReason)) != 1) {
            AftersaleRefund latest = mapper.getByRefundId(refundId);
            if (latest == null) throw notFound();
            if ("SUCCEEDED".equals(latest.getStatus())) return latest;
            throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "退款状态正在由其他请求恢复");
        }
        AftersaleRefund updated = mapper.getByRefundId(refundId);
        if (updated == null) throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "退款状态已变化，正在恢复");
        insertEvent(updated, nextStatus, updated.getFailureReason());
        return updated;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public AftersaleRefund markRetrying(String refundId, long expectedVersion) {
        // Use the same lock order as initial reservations (payment attempt, then refund row).
        // A FAILED intention still owns its authorized amount: it can be retried on the same
        // provider identity or receive a delayed success. Never release that amount to another refund.
        AftersaleRefund hint = mapper.getByRefundId(refundId);
        if (hint == null) throw notFound();
        CheckoutPaymentAttempt attempt = attemptMapper.lockByIdInternal(hint.getAttemptId());
        if (attempt == null || !"SUCCEEDED".equals(attempt.getStatus()) || !"CNY".equals(attempt.getCurrency())
                || attempt.getPaidFee() == null || attempt.getPayableFee() == null
                || !Objects.equals(attempt.getPaidFee(), attempt.getPayableFee())) {
            throw new CheckoutPaymentException("REFUND_EXCEEDS_PAID", "原支付尝试实收状态不可核验，不能重试退款");
        }
        AftersaleRefund current = mapper.lockByRefundId(refundId);
        if (current == null) throw notFound();
        if ("SUCCEEDED".equals(current.getStatus())) return current;
        if (!"FAILED".equals(current.getStatus())) {
            throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "只有已明確失败的原退款单可重试；请先查询原退款单");
        }
        if (!Objects.equals(current.getVersion(), expectedVersion)) {
            throw new CheckoutPaymentException("VERSION_CONFLICT", "退款单版本已变化，请刷新后再试");
        }
        if (current.getVersion() == null || current.getVersion() >= Integer.MAX_VALUE) {
            throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "退款单版本达到上限，需人工核验");
        }
        long attemptReserved = mapper.sumReservedByAttempt(current.getAttemptId());
        long childReserved = mapper.sumReservedByOrder(current.getAttemptId(), current.getOrderId());
        if (attemptReserved < current.getAmountFee() || childReserved < current.getAmountFee()
                || attemptReserved > attempt.getPaidFee() || childReserved > current.getOrderPayableFee()) {
            throw new CheckoutPaymentException("REFUND_EXCEEDS_PAID", "退款重试额度已被其他退款占用，拒绝超额重试");
        }
        if (mapper.updateStatus(refundId, current.getVersion(), "PROCESSING", current.getProviderRefundId(), null) != 1) {
            throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "退款重试已由其他请求启动，请查询原退款单");
        }
        AftersaleRefund updated = mapper.getByRefundId(refundId);
        insertEvent(updated, "PROCESSING", null);
        return updated;
    }

    public AftersaleRefund get(String refundId) { return mapper.getByRefundId(refundId); }
    public AftersaleRefund getByBusinessKey(String businessKey) { return mapper.getByBusinessKey(businessKey); }

    private Reservation existing(AftersaleRefund stored, AftersaleRefund candidate) {
        if (!Objects.equals(stored.getAuthorizationId(), candidate.getAuthorizationId())
                || !Objects.equals(stored.getAuthorizationDigest(), candidate.getAuthorizationDigest())
                || !Objects.equals(stored.getAmountFee(), candidate.getAmountFee())
                || !Objects.equals(stored.getOrderId(), candidate.getOrderId())
                || !Objects.equals(stored.getAttemptId(), candidate.getAttemptId())) {
            throw new CheckoutPaymentException("IDEMPOTENCY_CONFLICT", "售后业务键已绑定到不同的退款授权或金额快照");
        }
        return new Reservation(stored, false);
    }

    private void insertEvent(AftersaleRefund refund, String status, String failureReason) {
        long version = refund.getVersion() == null ? 1 : refund.getVersion();
        String eventStatus = "PENDING".equals(status) ? "PROCESSING" : status;
        RefundResultEventDTO payload = new RefundResultEventDTO(refund.getRefundId() + "_e" + version,
                refund.getAuthorizationId(), refund.getBusinessKey(), refund.getRefundId(), eventStatus,
                refund.getAmountFee(), refund.getCurrency(), refund.getChannel(), refund.getProviderRefundId(),
                version, Instant.now(), failureReason);
        AftersaleRefundOutbox event = new AftersaleRefundOutbox();
        event.setEventId(payload.eventId());
        event.setRefundId(refund.getRefundId());
        event.setEventVersion(version);
        try { event.setPayloadJson(objectMapper.writeValueAsString(payload)); }
        catch (Exception ex) { throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "退款结果通知未能写入发件箱"); }
        if (mapper.insertOutbox(event) != 1) {
            throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "退款结果通知未能可靠写入发件箱");
        }
        // A local commit inside a Seata branch is not a global commit.
        if (events != null && !RootContext.inGlobalTransaction()) events.publishEvent(new ResultReady());
    }

    private boolean validTransition(String status) {
        return "PENDING".equals(status) || "PROCESSING".equals(status) || "SUCCEEDED".equals(status)
                || "FAILED".equals(status) || "UNKNOWN".equals(status);
    }

    private String safeReason(String reason) {
        if (reason == null || reason.isBlank()) return null;
        String normalized = reason.replaceAll("[\\r\\n\\t]", " ").trim();
        return normalized.length() > 500 ? normalized.substring(0, 500) : normalized;
    }

    private CheckoutPaymentException notFound() {
        return new CheckoutPaymentException("PAYMENT_ATTEMPT_NOT_FOUND", "退款单不存在");
    }

    public record Reservation(AftersaleRefund refund, boolean created) { }
}
